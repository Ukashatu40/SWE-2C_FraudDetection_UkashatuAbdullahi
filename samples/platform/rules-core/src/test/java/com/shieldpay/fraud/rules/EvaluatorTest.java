package com.shieldpay.fraud.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shieldpay.fraud.events.v1.RuleActionType;
import com.shieldpay.fraud.rules.RuleCompiler.InvalidRuleException;
import com.shieldpay.fraud.rules.RuleEvaluator.Outcome;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.dataformat.yaml.YAMLMapper;

class EvaluatorTest {

    private static final String SCORE = "[{type: score_adjust, delta: 100}]";

    private static Rule rule(String id, int priority, String when, String actions, String extra) {
        return Sample.COMPILER.compile(new YAMLMapper().readTree("""
                {rule_id: %s, version: 1, name: A test rule, description: A rule that exists only in a test, category: amount, severity: low,
                 author: a, created_at: "2026-12-20T09:00:00Z", effective_date: "2026-12-28", entity_scope: cardholder, priority: %d,
                 when: %s, actions: %s, max_evaluation_time_ms: 1%s}""".formatted(id, priority, when, actions, extra)));
    }

    private static Rule rule(String id, int priority, String when) {
        return rule(id, priority, when, SCORE, "");
    }

    private static Outcome run(List<Rule> rules, Set<String> unavailable) {
        Map<String, Object> features = new HashMap<>(Sample.features());
        features.keySet().removeAll(unavailable);
        return Sample.evaluator().evaluate(rules, new Facts(Sample.transaction().build(), features, unavailable, Sample.REFERENCE), false);
    }

    // T is true, F is false and U is unknown for the sample transaction, which has no UPI data.
    private static final Map<String, String> LEAF = Map.of(
            "T", "{field: transaction.channel, operator: eq, value: ECOMMERCE}",
            "F", "{field: transaction.channel, operator: eq, value: ATM}",
            "U", "{field: transaction.is_upi_collect, operator: eq, value: true}");

    @ParameterizedTest
    @CsvSource({"T,T,TRUE,TRUE", "T,F,FALSE,TRUE", "T,U,UNKNOWN,TRUE", "F,F,FALSE,FALSE", "F,U,FALSE,UNKNOWN", "U,U,UNKNOWN,UNKNOWN", "U,T,UNKNOWN,TRUE", "U,F,FALSE,UNKNOWN"})
    void unknownFollowsThreeValuedLogic(String a, String b, Truth and, Truth or) {
        Facts facts = new Facts(Sample.transaction().build(), Map.of(), Set.of(), Sample.REFERENCE);
        assertThat(rule("AB-001", 1, "{and: [%s, %s]}".formatted(LEAF.get(a), LEAF.get(b))).when().test(facts)).isEqualTo(and);
        assertThat(rule("AB-001", 1, "{or: [%s, %s]}".formatted(LEAF.get(a), LEAF.get(b))).when().test(facts)).isEqualTo(or);
        assertThat(rule("AB-001", 1, "{not: {and: [%s, %s]}}".formatted(LEAF.get(a), LEAF.get(b))).when().test(facts)).isEqualTo(and.negate());
    }

    @Test
    void conditionsNestToAnyDepth() {
        String when = LEAF.get("T");
        for (int i = 0; i < 100; i++) {
            when = "{not: " + when + "}";
        }
        assertThat(run(List.of(rule("AB-001", 1, when)), Set.of()).results()).hasSize(1);
    }

    @Test
    void aShortCircuitRuleEndsTheEvaluation() {
        Rule stop = rule("AB-001", 1, LEAF.get("T"), "[{type: block}]", ", short_circuit: true");
        Outcome o = run(List.of(stop, rule("AB-002", 2, LEAF.get("T"))), Set.of());
        assertThat(Sample.ids(o)).containsExactly("AB-001");
        assertThat(o.shortCircuited()).isTrue();
        assertThat(o.blockRequested()).isTrue();
        assertThat(o.score()).isEqualTo(1000);
    }

    @Test
    void aRuleCanBuildOnAnEarlierRule() {
        Rule second = rule("AB-002", 2, "{field: rules.AB-001.triggered, operator: eq, value: true}");
        assertThat(Sample.ids(run(List.of(rule("AB-001", 1, LEAF.get("T")), second), Set.of()))).containsExactly("AB-001", "AB-002");
        assertThat(Sample.ids(run(List.of(rule("AB-001", 1, LEAF.get("F")), second), Set.of()))).isEmpty();
        assertThatThrownBy(() -> new RuleSet("x", Instant.EPOCH, List.of(second), List.of())).hasMessageContaining("not active before it");
    }

    @Test
    void theScoreIsTheSumOfTheDeltasUpTo1000() {
        List<Rule> rules = java.util.stream.IntStream.range(0, 12).mapToObj(i -> rule("AB-0%02d".formatted(i), i + 1, LEAF.get("T"))).toList();
        assertThat(run(rules.subList(0, 3), Set.of()).score()).isEqualTo(300);
        assertThat(run(rules, Set.of()).score()).isEqualTo(1000);
    }

    @Test
    void aFeatureThatCouldNotBeReadDegradesTheResult() {
        Outcome o = run(Sample.RULES.active(), Set.of("txn_count_10m", "prev_present_country"));
        assertThat(o.degraded()).isTrue();
        assertThat(o.undecided()).containsExactly("VEL-001");
        assertThat(o.missingFeatures()).containsExactly("txn_count_10m");
    }

    @Test
    void aFirstTransactionIsUndecidedButNotDegraded() {
        Outcome o = Sample.evaluate(t -> t.getCoreBuilder().setChannel(com.shieldpay.fraud.common.v1.Channel.CHANNEL_POS),
                new HashMap<>(java.util.Collections.singletonMap("prev_present_country", null)));
        assertThat(o.undecided()).containsExactly("GEO-001");
        assertThat(o.degraded()).isFalse();
    }

    @Test
    void rulesThatNoLongerFitTheBudgetAreSkippedAndReported() {
        RuleEvaluator noTime = new RuleEvaluator(-1, (r, t, n) -> { });
        Outcome o = noTime.evaluate(Sample.RULES.active(), new Facts(Sample.transaction().build(), Sample.features(), Set.of(), Sample.REFERENCE), false);
        assertThat(o.rulesEvaluated()).isZero();
        assertThat(o.degraded()).isTrue();
    }

    @Test
    void theResultExplainsItself() {
        Outcome o = Sample.evaluate(t -> { }, Map.of("txn_count_10m", 9.0));
        assertThat(o.results()).singleElement().satisfies(r -> {
            assertThat(r.getRuleId()).isEqualTo("VEL-001");
            assertThat(r.getMatchedValuesMap()).containsExactly(Map.entry("txn_count_10m", "9"));
            assertThat(r.getAction()).isEqualTo(RuleActionType.RULE_ACTION_TYPE_SCORE_ADJUST);
            assertThat(r.getActionsCount()).isEqualTo(2);
        });
    }

    @Test
    void aBadDefinitionIsRejectedWhenItIsCompiled() {
        assertThatThrownBy(() -> rule("AB-001", 1, "{field: transaction.colour, operator: eq, value: red}")).isInstanceOf(InvalidRuleException.class).hasMessageContaining("unknown field");
        assertThatThrownBy(() -> rule("AB-001", 1, "{field: device.browser, operator: regex, value: \"(open\"}")).isInstanceOf(InvalidRuleException.class).hasMessageContaining("invalid regex");
        assertThatThrownBy(() -> rule("AB-001", 1, "{field: transaction.id, operator: gt, value: 5, temporal_window: {aggregate: count, duration: 7m}}")).isInstanceOf(InvalidRuleException.class).hasMessageContaining("not registered");
        assertThatThrownBy(() -> rule("AB-001", 1, LEAF.get("T"), "[]", "")).isInstanceOf(InvalidRuleException.class);
    }

    @Test
    void aPatternBuiltToExplodeRunsInLinearTime() {
        Rule evil = rule("AB-001", 1, "{field: device.browser, operator: regex, value: \"^(a+)+$\"}");
        Facts facts = new Facts(Sample.transaction().setDevice(Sample.transaction().getDevice().toBuilder().setBrowser("a".repeat(5000) + "!")).build(), Map.of(), Set.of(), Sample.REFERENCE);
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2), () -> assertThat(evil.when().test(facts)).isEqualTo(Truth.FALSE));
    }

    @Test
    void theRuleSetSwitchesOnTheTimeOfTheTransaction() {
        Instant noon = Instant.parse("2026-12-30T12:00:00Z");
        RuleSet next = new RuleSet("next", noon, Sample.RULES.active(), List.of());
        RuleSet later = new RuleSet("later", noon.plusSeconds(3600), Sample.RULES.active(), List.of());
        RuleSetHolder holder = new RuleSetHolder(Sample.RULES);
        holder.schedule(next, noon.minusSeconds(600));
        assertThat(holder.at(noon.minusMillis(1))).isSameAs(Sample.RULES);
        assertThat(holder.at(noon)).isSameAs(next);
        holder.schedule(later, noon.plusSeconds(60));
        assertThat(holder.at(noon.plusSeconds(61))).isSameAs(next);
        assertThat(holder.at(noon.plusSeconds(3600))).isSameAs(later);
    }
}
