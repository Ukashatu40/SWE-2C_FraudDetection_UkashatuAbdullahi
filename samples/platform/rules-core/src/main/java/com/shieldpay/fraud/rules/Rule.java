package com.shieldpay.fraud.rules;

import com.shieldpay.fraud.common.v1.Severity;
import com.shieldpay.fraud.events.v1.RuleActionDetail;
import com.shieldpay.fraud.events.v1.RuleActionType;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** One compiled rule version. {@code features} are the window features its condition reads. */
public record Rule(String id, int version, String name, String category, Severity severity, int priority, boolean shortCircuit, Condition.Applicability appliesTo,
                   Condition when, List<RuleActionDetail> actions, long maxNanos, Set<String> features, Set<String> uses) {

    static final Comparator<Rule> ORDER = Comparator.comparingInt(Rule::priority).thenComparing(Rule::id);
    private static final List<RuleActionType> STRONGEST_FIRST = List.of(RuleActionType.RULE_ACTION_TYPE_BLOCK, RuleActionType.RULE_ACTION_TYPE_STEP_UP_AUTH,
            RuleActionType.RULE_ACTION_TYPE_SCORE_ADJUST, RuleActionType.RULE_ACTION_TYPE_FLAG, RuleActionType.RULE_ACTION_TYPE_NOTIFY);

    boolean has(RuleActionType type) {
        return actions.stream().anyMatch(a -> a.getType() == type);
    }

    RuleActionType strongestAction() {
        return STRONGEST_FIRST.stream().filter(this::has).findFirst().orElseThrow();
    }

    int scoreDelta() {
        return actions.stream().mapToInt(RuleActionDetail::getScoreDelta).sum();
    }

    public String ref() {
        return id + "@" + version;
    }
}
