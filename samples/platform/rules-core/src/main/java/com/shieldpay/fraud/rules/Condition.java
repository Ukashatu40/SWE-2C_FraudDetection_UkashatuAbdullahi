package com.shieldpay.fraud.rules;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/** A compiled condition tree. */
sealed interface Condition {

    Truth test(Facts facts);

    /** Adds the observed value of every comparison that holds, for the explanation of the decision (p.12). */
    void explain(Facts facts, Map<String, String> matched);

    record And(List<Condition> all) implements Condition {
        @Override
        public Truth test(Facts facts) {
            Truth result = Truth.TRUE;
            for (Condition c : all) {
                switch (c.test(facts)) {
                    case FALSE -> {
                        return Truth.FALSE;
                    }
                    case UNKNOWN -> result = Truth.UNKNOWN;
                    case TRUE -> { }
                }
            }
            return result;
        }

        @Override
        public void explain(Facts facts, Map<String, String> matched) {
            all.forEach(c -> c.explain(facts, matched));
        }
    }

    record Or(List<Condition> any) implements Condition {
        @Override
        public Truth test(Facts facts) {
            Truth result = Truth.FALSE;
            for (Condition c : any) {
                switch (c.test(facts)) {
                    case TRUE -> {
                        return Truth.TRUE;
                    }
                    case UNKNOWN -> result = Truth.UNKNOWN;
                    case FALSE -> { }
                }
            }
            return result;
        }

        @Override
        public void explain(Facts facts, Map<String, String> matched) {
            any.forEach(c -> c.explain(facts, matched));
        }
    }

    record Not(Condition inner) implements Condition {
        @Override
        public Truth test(Facts facts) {
            return inner.test(facts).negate();
        }

        @Override
        public void explain(Facts facts, Map<String, String> matched) {
            // The values inside a NOT are the ones that did not hold, so there is nothing to show.
        }
    }

    /** One comparison. {@code name} is the field, or the feature that answers a temporal window. */
    record Comparison(String name, Function<Facts, Object> value, Function<Facts, Predicate<Object>> test) implements Condition {
        @Override
        public Truth test(Facts facts) {
            Object actual = value.apply(facts);
            Predicate<Object> predicate = test.apply(facts);
            return actual == null || predicate == null ? Truth.UNKNOWN : Truth.of(predicate.test(actual));
        }

        @Override
        public void explain(Facts facts, Map<String, String> matched) {
            if (test(facts) == Truth.TRUE) {
                Object actual = value.apply(facts);
                matched.put(name, actual instanceof Double d && d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf(d.longValue()) : String.valueOf(actual));
            }
        }
    }

    /** Whether a rule applies at all. An empty set means every value. */
    record Applicability(Set<String> markets, Set<String> channels, Set<String> products) {
        boolean covers(Facts f) {
            return (markets.isEmpty() || markets.contains(f.tx.getCore().getMarket()))
                    && (channels.isEmpty() || channels.contains(f.tx.getCore().getChannel().name().replace("CHANNEL_", "")))
                    && (products.isEmpty() || products.contains(f.tx.getCard().getProductType()));
        }
    }
}
