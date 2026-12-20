package com.shieldpay.fraud.simulation;

import com.shieldpay.fraud.rules.Rule;
import com.shieldpay.fraud.rules.RuleEvaluator.Outcome;
import com.shieldpay.fraud.rules.RuleSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Counts of one backtest. A transaction is flagged when an active rule triggers that adds score, asks for a step-up or
 * blocks. It is challenged when a rule blocks it or asks for a step-up: only then does the customer notice.
 */
public final class BacktestResult {

    public static final class RuleCount {
        long truePositives;
        long falsePositives;
        long onlyThisRule;

        long triggered() {
            return truePositives + falsePositives;
        }
    }

    public static final class PatternCount {
        long transactions;
        long flagged;
        long challenged;
    }

    final RuleSet rules;
    final Map<String, RuleCount> byRule = new LinkedHashMap<>();
    final Map<String, PatternCount> byPattern = new TreeMap<>();
    final Map<String, long[]> shadowExtra = new LinkedHashMap<>();
    long evaluated;
    long fraud;
    long truePositives;
    long falsePositives;
    long challengedLegitimate;
    final Set<String> challengedCustomers = new HashSet<>();
    final Set<String> customers = new HashSet<>();
    long fraudMinor;
    long blockedFraudMinor;
    long steppedUpFraudMinor;

    BacktestResult(RuleSet rules) {
        this.rules = rules;
        rules.active().forEach(r -> byRule.put(r.id(), new RuleCount()));
        for (Rule r : rules.shadow()) {
            byRule.put(r.id(), new RuleCount());
            shadowExtra.put(r.id(), new long[2]);
        }
    }

    void add(LabelledTransaction item, Outcome active, Set<String> shadow) {
        boolean flagged = !active.results().isEmpty();
        boolean challenged = active.blockRequested() || active.stepUpRequested();
        long amount = item.transaction().getBaseAmount().getAmountMinor();
        String customer = item.transaction().getCore().getCardNumberHash();
        evaluated++;
        customers.add(customer);
        for (var r : active.results()) {
            RuleCount c = byRule.get(r.getRuleId());
            count(c, item.fraud());
            if (item.fraud() && active.results().size() == 1) {
                c.onlyThisRule++;
            }
        }
        for (String id : shadow) {
            count(byRule.get(id), item.fraud());
            if (!flagged) {
                shadowExtra.get(id)[item.fraud() ? 0 : 1]++;
            }
        }
        if (item.fraud()) {
            fraud++;
            fraudMinor += amount;
            PatternCount p = byPattern.computeIfAbsent(item.pattern(), x -> new PatternCount());
            p.transactions++;
            p.flagged += flagged ? 1 : 0;
            p.challenged += challenged ? 1 : 0;
            truePositives += flagged ? 1 : 0;
            if (active.blockRequested()) {
                blockedFraudMinor += amount;
            } else if (active.stepUpRequested()) {
                steppedUpFraudMinor += amount;
            }
        } else {
            falsePositives += flagged ? 1 : 0;
            if (challenged) {
                challengedLegitimate++;
                challengedCustomers.add(customer);
            }
        }
    }

    private static void count(RuleCount c, boolean fraud) {
        if (fraud) {
            c.truePositives++;
        } else {
            c.falsePositives++;
        }
    }

    public long flagged() {
        return truePositives + falsePositives;
    }

    public double detectionRate() {
        return ratio(truePositives, fraud);
    }

    public double falsePositiveRate() {
        return ratio(falsePositives, evaluated - fraud);
    }

    static double ratio(long part, long whole) {
        return whole == 0 ? 0 : (double) part / whole;
    }
}
