package com.shieldpay.fraud.ruleengine.application;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.features.FeatureReader;
import com.shieldpay.fraud.rules.Facts;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.rules.RuleEvaluator;
import com.shieldpay.fraud.rules.RuleEvaluator.Outcome;
import com.shieldpay.fraud.rules.RuleSet;
import com.shieldpay.fraud.rules.RuleSetHolder;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * The use case of this service: evaluate the rule set that is valid for a transaction. Holds no state of its own, so
 * any pod can answer any request and the service scales by adding pods.
 */
public final class EvaluateTransaction {

    /** {@code shadowWork} starts the shadow rules. The caller runs it after it has sent the answer. */
    public record Result(String ruleSetVersion, Outcome outcome, Runnable shadowWork) {}

    private final RuleSetHolder rules;
    private final ReferenceData reference;
    private final FeatureReader features;
    private final EvaluationObserver observer;
    private final Executor shadowExecutor;
    private final RuleEvaluator active;
    private final RuleEvaluator shadow;

    /** {@code shadowExecutor} must be bounded and must reject work it has no room for. */
    public EvaluateTransaction(RuleSetHolder rules, ReferenceData reference, FeatureReader features, EvaluationObserver observer, Executor shadowExecutor, Duration budget) {
        this.rules = rules;
        this.reference = reference;
        this.features = features;
        this.observer = observer;
        this.shadowExecutor = shadowExecutor;
        this.active = new RuleEvaluator(budget.toNanos(), (rule, result, nanos) -> observer.ruleEvaluated(rule, result, nanos, false));
        this.shadow = new RuleEvaluator(budget.toNanos(), (rule, result, nanos) -> observer.ruleEvaluated(rule, result, nanos, true));
    }

    public Result evaluate(EnrichedTransaction tx, Instant receivedAt) {
        RuleSet set = rules.at(receivedAt);
        Set<String> names = new HashSet<>(set.features());
        set.shadow().forEach(r -> names.addAll(r.features()));
        FeatureReader.Features read = features.recordAndRead(tx, names);
        Facts facts = new Facts(tx, read.values(), read.unavailable(), reference);
        Outcome outcome = active.evaluate(set.active(), facts, false);
        if (outcome.degraded()) {
            observer.degraded();
        }
        return new Result(set.version(), outcome, () -> startShadow(set, facts));
    }

    /** Under load shadow work is dropped, never a decision. */
    private void startShadow(RuleSet set, Facts facts) {
        if (set.shadow().isEmpty()) {
            return;
        }
        try {
            shadowExecutor.execute(() -> shadow.evaluate(set.shadow(), facts, true));
        } catch (RejectedExecutionException e) {
            observer.shadowDropped();
        }
    }
}
