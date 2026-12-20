package com.shieldpay.fraud.rules;

import com.shieldpay.fraud.events.v1.RuleActionType;
import com.shieldpay.fraud.events.v1.RuleResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Evaluates rules in priority order. */
public final class RuleEvaluator {

    /** Receives the cost of each rule, for metrics. */
    @FunctionalInterface
    public interface Listener {
        void evaluated(Rule rule, Truth result, long nanos);
    }

    /**
     * {@code undecided} lists rules whose condition stayed unknown. {@code missingFeatures} lists the features behind
     * them that could not be read. A rule without data to look at is undecided but does not degrade the result.
     */
    public record Outcome(int score, List<RuleResult> results, int rulesEvaluated, boolean shortCircuited, boolean blockRequested, boolean stepUpRequested,
                          boolean degraded, Set<String> undecided, Set<String> missingFeatures, long nanos) {}

    private static final int MAX_SCORE = 1000;

    private final long budgetNanos;
    private final Listener listener;

    /** {@code budgetNanos} limits one whole evaluation. Rules that no longer fit are skipped and the result is degraded. */
    public RuleEvaluator(long budgetNanos, Listener listener) {
        this.budgetNanos = budgetNanos;
        this.listener = listener;
    }

    public Outcome evaluate(List<Rule> rules, Facts facts, boolean shadow) {
        long start = System.nanoTime();
        long before = start;
        List<RuleResult> results = new ArrayList<>();
        Set<String> undecided = new TreeSet<>();
        Set<String> missingFeatures = new TreeSet<>();
        int score = 0;
        int evaluated = 0;
        boolean block = false;
        boolean stepUp = false;
        boolean shortCircuited = false;
        boolean outOfTime = false;
        for (Rule rule : rules) {
            if (!rule.appliesTo().covers(facts)) {
                continue;
            }
            if (before - start > budgetNanos) {
                outOfTime = true;
                break;
            }
            Truth truth = rule.when().test(facts);
            evaluated++;
            long now = System.nanoTime();
            listener.evaluated(rule, truth, now - before);
            if (truth == Truth.UNKNOWN) {
                undecided.add(rule.id());
                rule.features().stream().filter(facts.unavailable::contains).forEach(missingFeatures::add);
            } else if (truth == Truth.TRUE) {
                facts.triggered.add(rule.id());
                results.add(result(rule, facts, (now - before) / 1000, shadow));
                score += rule.scoreDelta();
                stepUp |= rule.has(RuleActionType.RULE_ACTION_TYPE_STEP_UP_AUTH);
                block |= rule.has(RuleActionType.RULE_ACTION_TYPE_BLOCK);
                if (rule.shortCircuit()) {
                    shortCircuited = true;
                    break;
                }
            }
            before = System.nanoTime();
        }
        int total = block ? MAX_SCORE : Math.clamp(score, 0, MAX_SCORE);
        boolean lookupFailed = !missingFeatures.isEmpty() || !undecided.isEmpty() && facts.tx.getDegradedComponentsCount() > 0;
        return new Outcome(total, results, evaluated, shortCircuited, block, stepUp, outOfTime || lookupFailed, undecided, missingFeatures, System.nanoTime() - start);
    }

    private static RuleResult result(Rule rule, Facts facts, long micros, boolean shadow) {
        Map<String, String> matched = new TreeMap<>();
        rule.when().explain(facts, matched);
        return RuleResult.newBuilder().setRuleId(rule.id()).setRuleVersion(rule.version()).setRuleName(rule.name()).setTriggered(true).setSeverity(rule.severity())
                .setAction(rule.strongestAction()).setScoreDelta(rule.scoreDelta()).putAllMatchedValues(matched).setEvalMicros((int) micros).setShadow(shadow)
                .addAllActions(rule.actions()).build();
    }
}
