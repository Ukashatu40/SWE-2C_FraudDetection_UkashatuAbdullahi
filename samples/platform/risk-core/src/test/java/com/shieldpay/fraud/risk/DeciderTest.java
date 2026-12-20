package com.shieldpay.fraud.risk;

import static com.shieldpay.fraud.common.v1.DecisionAction.DECISION_ACTION_AUTO_APPROVE;
import static com.shieldpay.fraud.common.v1.DecisionAction.DECISION_ACTION_AUTO_DECLINE;
import static com.shieldpay.fraud.common.v1.DecisionAction.DECISION_ACTION_MANUAL_REVIEW;
import static com.shieldpay.fraud.common.v1.DecisionAction.DECISION_ACTION_STEP_UP_AUTH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.shieldpay.fraud.common.v1.CardEnrichment;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.events.v1.AggregationStrategy;
import com.shieldpay.fraud.events.v1.EngineContribution;
import com.shieldpay.fraud.events.v1.FeatureContribution;
import com.shieldpay.fraud.events.v1.ModelRole;
import com.shieldpay.fraud.events.v1.ModelScore;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.events.v1.RuleResult;
import com.shieldpay.fraud.events.v1.SuspiciousRelationship;
import com.shieldpay.fraud.services.v1.AnalyseRelationshipsResponse;
import com.shieldpay.fraud.services.v1.EvaluateResponse;
import com.shieldpay.fraud.services.v1.ScoreResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.dataformat.yaml.YAMLMapper;

class DeciderTest {

    private static final Path CONFIGS = Path.of(System.getProperty("repo.root"), "configs");
    /** The real policy. */
    private static final RiskPolicy POLICY = policy(UnaryOperator.identity());

    private static RiskPolicy policy(UnaryOperator<String> change) {
        try {
            String yaml = Files.readString(CONFIGS.resolve("risk-scoring/policy.yaml"));
            return RiskPolicy.parse(new YAMLMapper().readTree(change.apply(yaml)));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static EnrichedTransaction tx(String market, Channel channel, String product) {
        return EnrichedTransaction.newBuilder().setCore(TransactionCore.newBuilder().setTransactionId("t-1").setCardNumberHash("secret-card").setMarket(market).setChannel(channel))
                .setCard(CardEnrichment.newBuilder().setProductType(product)).build();
    }

    private static final EnrichedTransaction ONLINE = tx("IN", Channel.CHANNEL_ECOMMERCE, "PLATINUM");

    private static EvaluateResponse.Builder rules(int score) {
        return EvaluateResponse.newBuilder().setRuleScore(score).setRuleSetVersion("rules-1");
    }

    private static ScoreResponse.Builder ml(int score) {
        return ScoreResponse.newBuilder().setMlScore(score).addModelScores(ModelScore.newBuilder().setModelVersion("model-2").setRole(ModelRole.MODEL_ROLE_CHALLENGER))
                .addModelScores(ModelScore.newBuilder().setModelVersion("model-1").setRole(ModelRole.MODEL_ROLE_CHAMPION));
    }

    private static AnalyseRelationshipsResponse.Builder graph(int score) {
        return AnalyseRelationshipsResponse.newBuilder().setGraphScore(score);
    }

    private static Signals signals(Object rules, Object ml, Object graph) {
        return new Signals(Optional.ofNullable((EvaluateResponse.Builder) rules).map(EvaluateResponse.Builder::build), Optional.ofNullable((ScoreResponse.Builder) ml).map(ScoreResponse.Builder::build),
                Optional.ofNullable((AnalyseRelationshipsResponse.Builder) graph).map(AnalyseRelationshipsResponse.Builder::build));
    }

    private static RiskDecision decide(AggregationStrategy strategy, EnrichedTransaction tx, Signals s) {
        return new Decider(POLICY.withStrategy(strategy)).decide(tx, s).build();
    }

    private static final AggregationStrategy WEIGHTED = AggregationStrategy.AGGREGATION_STRATEGY_WEIGHTED_LINEAR;
    private static final AggregationStrategy MAX = AggregationStrategy.AGGREGATION_STRATEGY_MAX;
    private static final AggregationStrategy BAYES = AggregationStrategy.AGGREGATION_STRATEGY_BAYESIAN;

    @Test
    void weightedLinearGivesTheExampleOfTheEventSchemas() {
        RiskDecision d = decide(WEIGHTED, ONLINE, signals(rules(520), ml(640), graph(760)));
        assertThat(d.getRiskScore()).isEqualTo(628);
        assertThat(d.getAction()).isEqualTo(DECISION_ACTION_MANUAL_REVIEW);
        assertThat(d.getContributionsList()).extracting(EngineContribution::getWeightedContribution).containsExactly(208, 192, 228);
        assertThat(d.getDegraded()).isFalse();
    }

    @Test
    void weightsDependOnChannelAndMarket() {
        Signals s = signals(rules(1000), ml(0), graph(0));
        assertThat(decide(WEIGHTED, ONLINE, s).getRiskScore()).isEqualTo(400);
        assertThat(decide(WEIGHTED, tx("IN", Channel.CHANNEL_ATM, "CLASSIC"), s).getRiskScore()).isEqualTo(500);
        assertThat(decide(WEIGHTED, tx("IN", Channel.CHANNEL_UPI, "CLASSIC"), signals(rules(0), ml(0), graph(1000))).getRiskScore()).isEqualTo(400);
        assertThat(decide(WEIGHTED, tx("SG", Channel.CHANNEL_UPI, "CLASSIC"), signals(rules(0), ml(0), graph(1000))).getRiskScore()).isEqualTo(300);
    }

    @Test
    void maximumTakesTheHighestSignal() {
        RiskDecision d = decide(MAX, ONLINE, signals(rules(120), ml(830), graph(40)));
        assertThat(d.getRiskScore()).isEqualTo(830);
        assertThat(d.getAction()).isEqualTo(DECISION_ACTION_AUTO_DECLINE);
        assertThat(d.getContributionsList()).extracting(EngineContribution::getWeightedContribution).containsExactly(0, 830, 0);
    }

    @Test
    void bayesAddsTheEvidenceInLogOdds() {
        // prior 0.01; rules 250 says 0.036 and half of that step counts; ml 500 says 0.5; the graph at 0 says nothing
        double prior = Math.log(0.01 / 0.99);
        double odds = prior + 0.5 * (Math.log(0.036 / 0.964) - prior) + (0 - prior);
        RiskDecision d = decide(BAYES, ONLINE, signals(rules(250), ml(500), graph(0)));
        assertThat((double) d.getRiskScore()).isCloseTo(1000 / (1 + Math.exp(-odds)), within(0.5));
        assertThat(d.getRiskScore()).as("two signals together weigh more than the stronger one").isGreaterThan(500);
        assertThat(decide(BAYES, ONLINE, signals(rules(0), ml(500), graph(0))).getRiskScore()).as("silent engines change nothing").isEqualTo(500);
    }

    @ParameterizedTest
    @CsvSource({"199, AUTO_APPROVE", "200, STEP_UP_AUTH", "599, STEP_UP_AUTH", "600, MANUAL_REVIEW", "799, MANUAL_REVIEW", "800, AUTO_DECLINE", "1000, AUTO_DECLINE", "0, AUTO_APPROVE"})
    void bandsOfTheBrief(int score, String action) {
        assertThat(decide(MAX, tx("SG", Channel.CHANNEL_POS, "CLASSIC"), signals(rules(score), ml(0), graph(0))).getAction()).isEqualTo(DecisionAction.valueOf("DECISION_ACTION_" + action));
    }

    @Test
    void theMostSpecificProfileWins() {
        Signals s = signals(rules(0), ml(720), graph(0));
        assertThat(decide(MAX, tx("SG", Channel.CHANNEL_ATM, "CLASSIC"), s)).returns("ATM-v1", RiskDecision::getThresholdProfileId).returns(DECISION_ACTION_AUTO_DECLINE, RiskDecision::getAction);
        assertThat(decide(MAX, ONLINE, s)).returns("DEFAULT-v1", RiskDecision::getThresholdProfileId).returns(DECISION_ACTION_MANUAL_REVIEW, RiskDecision::getAction);
        assertThat(decide(MAX, tx("IN", Channel.CHANNEL_UPI, "CORPORATE"), s).getThresholdProfileId()).as("two keys beat one").isEqualTo("IN-UPI-v1");
    }

    @Test
    void withoutTheModelApprovalIsStricter() {
        RiskDecision normal = decide(MAX, ONLINE, signals(rules(150), ml(0), graph(0)));
        RiskDecision degraded = decide(MAX, ONLINE, signals(rules(150), null, graph(0)));
        assertThat(normal.getAction()).isEqualTo(DECISION_ACTION_AUTO_APPROVE);
        assertThat(degraded.getAction()).isEqualTo(DECISION_ACTION_STEP_UP_AUTH);
        assertThat(degraded.getDegradedComponentsList()).containsExactly("ml");
        assertThat(degraded.getReasonCodesList()).containsExactly("FALLBACK_ML");
        assertThat(degraded.getExplanationText()).contains("Not complete: ml");
        assertThat(degraded.getContributionsList()).filteredOn(c -> !c.getAvailable()).extracting(EngineContribution::getEngineValue).containsExactly(2);
    }

    @Test
    void withoutTheGraphAMarginIsAddedButNeverDeclines() {
        RiskDecision d = decide(MAX, ONLINE, signals(rules(160), ml(0), null));
        assertThat(d.getRiskScore()).isEqualTo(210);
        assertThat(d.getSafetyMarginApplied()).isEqualTo(50);
        assertThat(d.getAction()).isEqualTo(DECISION_ACTION_STEP_UP_AUTH);
        RiskDecision close = decide(MAX, ONLINE, signals(rules(780), ml(0), null));
        assertThat(close.getRiskScore()).isEqualTo(799);
        assertThat(close.getSafetyMarginApplied()).isEqualTo(19);
        assertThat(decide(WEIGHTED, ONLINE, signals(rules(700), ml(700), null)).getRiskScore()).as("weights are shared out again").isEqualTo(750);
    }

    @Test
    void missingInputsOfAnEngineCountAsDegraded() {
        RiskDecision d = decide(MAX, ONLINE, signals(rules(0).setDegraded(true), ml(150).addMissingFeatures("txn_count_10m"), graph(0)));
        assertThat(d.getDegradedComponentsList()).containsExactly("rules:partial", "ml:partial");
        assertThat(d.getAction()).isEqualTo(DECISION_ACTION_STEP_UP_AUTH);
    }

    @Test
    void whenNothingIsKnownTheCustomerIsAsked() {
        RiskDecision d = decide(BAYES, ONLINE, signals(null, null, null));
        assertThat(d.getAction()).isEqualTo(DECISION_ACTION_STEP_UP_AUTH);
        assertThat(d.getExplanationText()).contains("No engine answered");
    }

    @Test
    void aSilentGraphAloneIsNoReasonToApprove() {
        for (AggregationStrategy strategy : new AggregationStrategy[] {WEIGHTED, MAX, BAYES}) {
            assertThat(decide(strategy, ONLINE, signals(null, null, graph(0))).getAction()).isEqualTo(DECISION_ACTION_STEP_UP_AUTH);
        }
        assertThat(decide(MAX, ONLINE, signals(null, null, graph(700))).getAction()).as("what the graph finds still counts").isEqualTo(DECISION_ACTION_MANUAL_REVIEW);
    }

    @Test
    void ruleActionsAreRespectedByEveryStrategy() {
        for (AggregationStrategy strategy : new AggregationStrategy[] {WEIGHTED, MAX, BAYES}) {
            assertThat(decide(strategy, ONLINE, signals(rules(10).setBlockRequested(true), ml(0), graph(0))).getAction()).isEqualTo(DECISION_ACTION_AUTO_DECLINE);
            assertThat(decide(strategy, ONLINE, signals(rules(10).setStepUpRequested(true), ml(0), graph(0))).getAction()).isEqualTo(DECISION_ACTION_STEP_UP_AUTH);
        }
    }

    /** Found by the smoke test of Day 10: a very sure model outvoted the device of a confirmed fraudster. */
    @Test
    void theDeviceOfAFraudsterIsNeverApprovedHoweverSureTheModelIs() {
        for (AggregationStrategy strategy : new AggregationStrategy[] {WEIGHTED, MAX, BAYES}) {
            RiskDecision d = decide(strategy, ONLINE, signals(rules(0), ml(1), graph(800).setHopsToKnownFraud(1)));
            assertThat(d.getAction()).isNotEqualTo(DecisionAction.DECISION_ACTION_AUTO_APPROVE);
        }
        RiskDecision d = decide(BAYES, ONLINE, signals(rules(0), ml(1), graph(800).setHopsToKnownFraud(1)));
        assertThat(d.getAction()).isEqualTo(DECISION_ACTION_STEP_UP_AUTH);
        assertThat(d.getExplanationText()).contains("The graph demands a step-up");
        assertThat(decide(BAYES, ONLINE, signals(rules(0), ml(1), graph(600).setHopsToKnownFraud(2))).getAction()).as("two steps are no proof").isEqualTo(DecisionAction.DECISION_ACTION_AUTO_APPROVE);
    }

    @Test
    void theExplanationHasWhatPage13AsksForAndNoPersonalData() {
        RuleResult rule = RuleResult.newBuilder().setRuleId("VEL-001").setRuleName("Many transactions").setTriggered(true).putMatchedValues("txn_count_10m", "6").build();
        RiskDecision d = decide(WEIGHTED, ONLINE, signals(rules(520).addResults(rule).addResults(RuleResult.newBuilder().setRuleId("BEH-002").setTriggered(true).setShadow(true)),
                ml(640).addTopContributions(FeatureContribution.newBuilder().setFeatureName("is_new_device").setContribution(1.2)).addTopContributions(FeatureContribution.newBuilder().setFeatureName("card_age_days").setContribution(-0.4)),
                graph(760).setHopsToKnownFraud(2).setCommunitySuspicionScore(0.7).setCentralityRank(3).addRelationships(SuspiciousRelationship.newBuilder().setRelationship("SHARED_DEVICE"))));
        assertThat(d.getTriggeredRulesList()).as("shadow rules are no reason").containsExactly(rule);
        assertThat(d.getTopFeaturesCount()).isEqualTo(2);
        assertThat(d.getHopsToKnownFraud()).isEqualTo(2);
        assertThat(d.getGraphCentralityRank()).isEqualTo(3);
        assertThat(d.getModelVersion()).isEqualTo("model-1");
        assertThat(d.getRuleSetVersion()).isEqualTo("rules-1");
        assertThat(d.getReasonCodesList()).containsExactly("RULE_VEL-001", "ML_SCORE_RAISED", "GRAPH_LINK");
        assertThat(d.getExplanationText()).isEqualTo("Score 628 of 1000, manual review under profile DEFAULT-v1. Weighted linear: rules 520 (weight 0.40, 208 points), ML 640 (weight 0.30, 192 points), "
                + "graph 760 (weight 0.30, 228 points). Triggered rules: VEL-001 Many transactions. Raised the ML score most: is_new_device. The card is 2 steps from confirmed fraud.").doesNotContain("secret-card");
    }

    @Test
    void refusesAPolicyWithAMistake() {
        assertThatThrownBy(() -> policy(y -> y.replace("{rules: 0.4, ml: 0.3, graph: 0.3}", "{rules: 0.4, ml: 0.3, graph: 0.2}"))).hasMessageContaining("add up to 1");
        assertThatThrownBy(() -> policy(y -> y.replace("{id: DEFAULT-v1, approve_below: 200, review_from: 600", "{id: DEFAULT-v1, approve_below: 700, review_from: 600"))).hasMessageContaining("not in order");
        assertThatThrownBy(() -> policy(y -> y.replace("{id: DEFAULT-v1,", "{id: DEFAULT-v1, market: IN,"))).hasMessageContaining("without market, channel and product");
        assertThatThrownBy(() -> policy(y -> y.replace("rules: {margin: 0, approve_below: 20", "rules: {margin: 0, approve_below: 10"))).hasMessageContaining("stop every customer");
        assertThatThrownBy(() -> policy(y -> y.replace("{id: ATM-v1", "{id: IN-UPI-v1"))).hasMessageContaining("same scope or id");
        assertThatThrownBy(() -> policy(y -> y.replace("[450, 0.9]", "[450, 0.001]"))).hasMessageContaining("must not mean less fraud");
    }
}
