package com.shieldpay.fraud.risk;

import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.AggregationStrategy;
import com.shieldpay.fraud.events.v1.Engine;
import com.shieldpay.fraud.events.v1.EngineContribution;
import com.shieldpay.fraud.events.v1.ModelRole;
import com.shieldpay.fraud.events.v1.ModelScore;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.events.v1.RuleResult;
import com.shieldpay.fraud.risk.RiskPolicy.Fallback;
import com.shieldpay.fraud.risk.RiskPolicy.Profile;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The decision of p.12: aggregate, add fallback margins, respect the actions of rules, compare with the limits,
 * explain. The same input always gives the same decision. Thread-safe.
 */
public final class Decider {

    private static final Map<Engine, String> NAMES = Map.of(Engine.ENGINE_RULES, "rules", Engine.ENGINE_ML, "ml", Engine.ENGINE_GRAPH, "graph");

    private final RiskPolicy policy;

    public Decider(RiskPolicy policy) {
        this.policy = policy;
    }

    public RiskPolicy policy() {
        return policy;
    }

    /** Everything except the header, the latency and the time, which belong to the service. */
    public RiskDecision.Builder decide(EnrichedTransaction tx, Signals signals) {
        Map<Engine, Integer> scores = new EnumMap<>(Engine.class);
        List<String> degraded = new ArrayList<>();
        Profile profile = policy.profile(tx);
        int margin = 0;
        for (Engine engine : List.of(Engine.ENGINE_RULES, Engine.ENGINE_ML, Engine.ENGINE_GRAPH)) {
            if (!policy.enabled().contains(engine)) {
                continue;
            }
            Fallback fallback = policy.fallbacks().get(engine);
            Integer score = score(engine, signals);
            if (score == null) {
                degraded.add(NAMES.get(engine));
                margin += fallback.margin();
                profile = profile.approvingBelow(fallback.approveBelow());
            } else {
                scores.put(engine, score);
                if (partial(engine, signals)) {
                    degraded.add(NAMES.get(engine) + ":partial");
                    margin += fallback.partialMargin();
                    profile = profile.approvingBelow(fallback.partialApproveBelow());
                }
            }
        }
        AggregationStrategy strategy = RiskPolicy.first(policy.strategies(), tx);
        RiskDecision.Builder decision = RiskDecision.newBuilder().setStrategy(strategy);
        int score;
        if (scores.isEmpty()) {
            margin = 0;
            score = Math.max(policy.nothingKnownScore(), profile.approveBelow());
        } else {
            Aggregation.Result result = Aggregation.combine(strategy, policy, tx, scores);
            score = (int) Math.round(result.score());
            // Our own failure may cost a customer some time, but must not block the payment by itself.
            margin = Math.min(margin, Math.max(0, profile.declineFrom() - 1 - score));
            score += margin;
            if (!scores.containsKey(Engine.ENGINE_RULES) && !scores.containsKey(Engine.ENGINE_ML)) {
                // Most fraud has no link in the graph, so a silent graph alone is no reason to approve.
                score = Math.max(score, Math.max(policy.nothingKnownScore(), profile.approveBelow()));
            }
            scores.forEach((engine, s) -> decision.addContributions(EngineContribution.newBuilder().setEngine(engine).setScore(s).setWeight(result.weights().get(engine))
                    .setWeightedContribution((int) Math.round(result.points().get(engine))).setAvailable(true)));
        }
        policy.enabled().stream().sorted().filter(e -> !scores.containsKey(e)).forEach(e -> decision.addContributions(EngineContribution.newBuilder().setEngine(e)));
        boolean block = signals.rules().isPresent() && signals.rules().get().getBlockRequested();
        boolean ruleStepUp = signals.rules().isPresent() && signals.rules().get().getStepUpRequested();
        boolean graphStepUp = scores.getOrDefault(Engine.ENGINE_GRAPH, 0) >= policy.graphStepUpFrom();
        if (block) {
            score = Math.max(score, profile.declineFrom());
        } else if (ruleStepUp || graphStepUp) {
            score = Math.max(score, profile.approveBelow());
        }
        evidence(decision, signals);
        decision.setTransactionId(tx.getCore().getTransactionId()).setCardNumberHash(tx.getCore().getCardNumberHash()).setRiskScore(score).setAction(action(score, profile))
                .setThresholdProfileId(profile.id()).setMarket(tx.getCore().getMarket()).setChannel(tx.getCore().getChannel()).setCardProduct(tx.getCard().getProductType())
                .setDegraded(!degraded.isEmpty()).addAllDegradedComponents(degraded).setSafetyMarginApplied(margin);
        return decision.addAllReasonCodes(Explanation.reasonCodes(decision)).setExplanationText(Explanation.text(decision, block, ruleStepUp, graphStepUp));
    }

    private static Integer score(Engine engine, Signals s) {
        return switch (engine) {
            case ENGINE_RULES -> s.rules().map(r -> r.getRuleScore()).orElse(null);
            case ENGINE_ML -> s.ml().map(r -> r.getMlScore()).orElse(null);
            default -> s.graph().map(r -> r.getGraphScore()).orElse(null);
        };
    }

    private static boolean partial(Engine engine, Signals s) {
        return engine == Engine.ENGINE_RULES && s.rules().orElseThrow().getDegraded() || engine == Engine.ENGINE_ML && s.ml().orElseThrow().getMissingFeaturesCount() > 0
                || engine == Engine.ENGINE_GRAPH && s.graph().orElseThrow().getDegraded();
    }

    private static DecisionAction action(int score, Profile p) {
        if (score >= p.declineFrom()) {
            return DecisionAction.DECISION_ACTION_AUTO_DECLINE;
        }
        if (score >= p.reviewFrom()) {
            return DecisionAction.DECISION_ACTION_MANUAL_REVIEW;
        }
        return score >= p.approveBelow() ? DecisionAction.DECISION_ACTION_STEP_UP_AUTH : DecisionAction.DECISION_ACTION_AUTO_APPROVE;
    }

    /** What p.13 asks to keep: triggered rules with matched values, top features, graph findings and versions. */
    private static void evidence(RiskDecision.Builder decision, Signals signals) {
        signals.rules().ifPresent(r -> {
            decision.setRuleSetVersion(r.getRuleSetVersion());
            r.getResultsList().stream().filter(x -> !x.getShadow()).filter(RuleResult::getTriggered).forEach(decision::addTriggeredRules);
        });
        signals.ml().ifPresent(m -> {
            decision.addAllTopFeatures(m.getTopContributionsList());
            m.getModelScoresList().stream().filter(x -> x.getRole() == ModelRole.MODEL_ROLE_CHAMPION).findFirst().map(ModelScore::getModelVersion).ifPresent(decision::setModelVersion);
        });
        signals.graph().ifPresent(g -> {
            decision.addAllGraphRelationships(g.getRelationshipsList()).addAllTopologyMatches(g.getTopologyMatchesList()).setCommunitySuspicionScore(g.getCommunitySuspicionScore());
            if (g.getCentralityRank() > 0) {
                decision.setGraphCentralityRank(g.getCentralityRank());
            }
            if (g.hasHopsToKnownFraud()) {
                decision.setHopsToKnownFraud(g.getHopsToKnownFraud());
            }
        });
    }
}
