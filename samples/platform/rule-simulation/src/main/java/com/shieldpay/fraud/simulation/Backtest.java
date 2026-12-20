package com.shieldpay.fraud.simulation;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.features.InMemoryWindows;
import com.shieldpay.fraud.events.v1.RuleResult;
import com.shieldpay.fraud.rules.Facts;
import com.shieldpay.fraud.rules.ReferenceData;
import com.shieldpay.fraud.rules.RuleEvaluator;
import com.shieldpay.fraud.rules.RuleEvaluator.Outcome;
import com.shieldpay.fraud.rules.RuleSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Replays history in the order it was received, with the evaluator and the window definitions of production. The
 * windows are rebuilt from the transactions themselves, so no rule can see anything that came later.
 */
public final class Backtest {

    private final FeatureRegistry registry;
    private final ReferenceData reference;
    private final RuleSet rules;
    private final RuleEvaluator evaluator = new RuleEvaluator(Long.MAX_VALUE, (rule, result, nanos) -> { });

    public Backtest(FeatureRegistry registry, ReferenceData reference, RuleSet rules) {
        this.registry = registry;
        this.reference = reference;
        this.rules = rules;
    }

    public BacktestResult run(Iterable<LabelledTransaction> history, int warmUpDays) {
        InMemoryWindows windows = new InMemoryWindows(registry);
        BacktestResult result = new BacktestResult(rules);
        long countFrom = Long.MIN_VALUE;
        long last = Long.MIN_VALUE;
        for (LabelledTransaction item : history) {
            EnrichedTransaction tx = item.transaction();
            long at = tx.getCore().getReceivedAt().getSeconds();
            if (at < last) {
                throw new IllegalArgumentException("history is not in the order of receipt at " + tx.getCore().getTransactionId());
            }
            if (last == Long.MIN_VALUE) {
                countFrom = at + warmUpDays * 86_400L;
            }
            last = at;
            Map<String, Object> features = windows.apply(tx, true, registry.features());
            features.putAll(item.batchFeatures());
            if (at < countFrom) {
                continue;
            }
            Facts facts = new Facts(tx, features, Set.of(), reference);
            Outcome active = evaluator.evaluate(rules.active(), facts, false);
            Set<String> shadow = new HashSet<>();
            evaluator.evaluate(rules.shadow(), facts, true).results().stream().map(RuleResult::getRuleId).forEach(shadow::add);
            result.add(item, active, shadow);
        }
        return result;
    }
}
