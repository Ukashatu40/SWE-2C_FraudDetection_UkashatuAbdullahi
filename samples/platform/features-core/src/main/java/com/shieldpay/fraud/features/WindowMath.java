package com.shieldpay.fraud.features;

import com.shieldpay.fraud.features.FeatureRegistry.Column;
import com.shieldpay.fraud.features.FeatureRegistry.Feature;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The definition of every window aggregate. The Redis script of the feature store implements the same rules,
 * and a test compares the two on random data.
 *
 * <p>A window covers (now - duration, now]. Entries are ordered by time, then by encoded text, as in Redis.
 */
public final class WindowMath {

    private WindowMath() {}

    /** Returns a Double or String, or null when the window cannot answer (no entry, or no known amount). */
    public static Object compute(List<WindowEntry> ordered, long now, Feature feature, String currentId) {
        long from = now - feature.window().toMillis();
        long count = 0;
        long sum = 0;
        long amounts = 0;
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        Set<String> distinct = new HashSet<>();
        WindowEntry previous = null;
        for (WindowEntry e : ordered) {
            if (e.at() <= from || e.at() > now) {
                continue;
            }
            count++;
            if (e.amountMinor() != null) {
                amounts++;
                sum += e.amountMinor();
                min = Math.min(min, e.amountMinor());
                max = Math.max(max, e.amountMinor());
            }
            if (feature.aggregate() == Aggregate.COUNT_DISTINCT) {
                distinct.add(column(e, feature.column()));
            }
            if (!e.id().equals(currentId)) {
                previous = e;
            }
        }
        return switch (feature.aggregate()) {
            case COUNT -> (double) count;
            case COUNT_DISTINCT -> (double) distinct.size();
            case SUM -> sum / 100.0;
            case AVG -> amounts == 0 ? null : sum / 100.0 / amounts;
            case MIN -> amounts == 0 ? null : min / 100.0;
            case MAX -> amounts == 0 ? null : max / 100.0;
            case PREVIOUS -> previous == null ? null : column(previous, feature.column());
            case PREVIOUS_AGE_S -> previous == null ? null : (now - previous.at()) / 1000.0;
        };
    }

    private static String column(WindowEntry e, Column column) {
        return switch (column) {
            case ID -> e.id();
            case AMOUNT -> String.valueOf(e.amountMinor());
            case MERCHANT -> e.merchant();
            case COUNTRY -> e.country();
            case CARD -> e.card();
        };
    }
}
