package com.shieldpay.fraud.risk;

import com.shieldpay.fraud.events.v1.AggregationStrategy;
import com.shieldpay.fraud.events.v1.Engine;
import com.shieldpay.fraud.events.v1.EngineContribution;
import com.shieldpay.fraud.events.v1.FeatureContribution;
import com.shieldpay.fraud.events.v1.RiskDecisionOrBuilder;
import com.shieldpay.fraud.events.v1.TopologyMatch;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Reason codes and the sentence for analysts, auditors and disputes. Names rules and features, never personal data. */
final class Explanation {

    private static final Map<Engine, String> LABELS = Map.of(Engine.ENGINE_RULES, "rules", Engine.ENGINE_ML, "ML", Engine.ENGINE_GRAPH, "graph");
    private static final Map<AggregationStrategy, String> STRATEGIES = Map.of(AggregationStrategy.AGGREGATION_STRATEGY_WEIGHTED_LINEAR, "Weighted linear", AggregationStrategy.AGGREGATION_STRATEGY_MAX,
            "Highest signal", AggregationStrategy.AGGREGATION_STRATEGY_BAYESIAN, "Bayesian");

    private Explanation() {}

    static List<String> reasonCodes(RiskDecisionOrBuilder d) {
        List<String> codes = new ArrayList<>();
        d.getTriggeredRulesList().forEach(r -> codes.add("RULE_" + r.getRuleId()));
        d.getContributionsList().stream().filter(c -> c.getEngine() == Engine.ENGINE_ML && c.getScore() >= 200).forEach(c -> codes.add("ML_SCORE_RAISED"));
        if (d.getGraphRelationshipsCount() > 0) {
            codes.add("GRAPH_LINK");
        }
        d.getTopologyMatchesList().forEach(m -> codes.add("GRAPH_" + m.getTemplateId()));
        d.getDegradedComponentsList().forEach(c -> codes.add("FALLBACK_" + c.toUpperCase(Locale.ROOT).replace(':', '_')));
        return codes;
    }

    static String text(RiskDecisionOrBuilder d, boolean block, boolean ruleStepUp, boolean graphStepUp) {
        StringBuilder s = new StringBuilder("Score ").append(d.getRiskScore()).append(" of 1000, ").append(switch (d.getAction()) {
            case DECISION_ACTION_AUTO_APPROVE -> "approved";
            case DECISION_ACTION_STEP_UP_AUTH -> "step-up authentication";
            case DECISION_ACTION_MANUAL_REVIEW -> "manual review";
            default -> "declined";
        }).append(" under profile ").append(d.getThresholdProfileId()).append('.');
        List<EngineContribution> answered = d.getContributionsList().stream().filter(EngineContribution::getAvailable).toList();
        if (answered.isEmpty()) {
            s.append(" No engine answered, so nothing is known about this transaction.");
        } else {
            s.append(' ').append(STRATEGIES.get(d.getStrategy())).append(": ").append(answered.stream().map(c -> String.format(Locale.ROOT, "%s %d (weight %.2f, %d points)",
                    LABELS.get(c.getEngine()), c.getScore(), c.getWeight(), c.getWeightedContribution())).collect(Collectors.joining(", "))).append('.');
        }
        if (d.getTriggeredRulesCount() > 0) {
            s.append(" Triggered rules: ").append(d.getTriggeredRulesList().stream().map(r -> r.getRuleId() + " " + r.getRuleName()).collect(Collectors.joining("; "))).append('.');
        }
        if (block || ruleStepUp) {
            s.append(block ? " A rule demands a decline." : " A rule demands a step-up.");
        }
        if (graphStepUp && !block) {
            s.append(" The graph demands a step-up.");
        }
        List<FeatureContribution> raised = d.getTopFeaturesList().stream().filter(f -> f.getContribution() > 0).toList();
        if (!raised.isEmpty()) {
            s.append(" Raised the ML score most: ").append(raised.stream().map(FeatureContribution::getFeatureName).collect(Collectors.joining(", "))).append('.');
        }
        if (d.hasHopsToKnownFraud()) {
            s.append(switch (d.getHopsToKnownFraud()) {
                case 0 -> " The card belongs to a confirmed fraudster.";
                case 1 -> " The card is 1 step from confirmed fraud.";
                default -> " The card is " + d.getHopsToKnownFraud() + " steps from confirmed fraud.";
            });
        }
        if (d.getTopologyMatchesCount() > 0) {
            s.append(" Known patterns: ").append(d.getTopologyMatchesList().stream().map(TopologyMatch::getTemplateName).collect(Collectors.joining(", "))).append('.');
        }
        if (d.getDegraded()) {
            s.append(" Not complete: ").append(String.join(", ", d.getDegradedComponentsList())).append(d.getSafetyMarginApplied() > 0 ? "; " + d.getSafetyMarginApplied() + " points were added for safety." : "; a stricter approval limit was used.");
        }
        return s.toString();
    }
}
