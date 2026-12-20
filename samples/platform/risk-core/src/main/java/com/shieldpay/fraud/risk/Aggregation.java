package com.shieldpay.fraud.risk;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.AggregationStrategy;
import com.shieldpay.fraud.events.v1.Engine;
import java.util.EnumMap;
import java.util.Map;

/** The three ways of p.12 to make one score out of the scores of the engines that answered. */
final class Aggregation {

    /** {@code points} shows how much of the score comes from each engine. It adds up to the score, apart from rounding. */
    record Result(double score, Map<Engine, Double> weights, Map<Engine, Double> points) {}

    private Aggregation() {}

    static Result combine(AggregationStrategy strategy, RiskPolicy policy, EnrichedTransaction tx, Map<Engine, Integer> scores) {
        return switch (strategy) {
            case AGGREGATION_STRATEGY_WEIGHTED_LINEAR -> weighted(RiskPolicy.first(policy.weights(), tx), scores);
            case AGGREGATION_STRATEGY_MAX -> max(scores);
            case AGGREGATION_STRATEGY_BAYESIAN -> bayesian(policy, scores);
            default -> throw new IllegalArgumentException("unknown strategy " + strategy);
        };
    }

    /** The weight of a missing engine is shared out among the others, in proportion to their own weight. */
    private static Result weighted(Map<Engine, Double> configured, Map<Engine, Integer> scores) {
        double total = scores.keySet().stream().mapToDouble(configured::get).sum();
        Map<Engine, Double> weights = new EnumMap<>(Engine.class);
        Map<Engine, Double> points = new EnumMap<>(Engine.class);
        double sum = 0;
        for (var e : scores.entrySet()) {
            double w = configured.get(e.getKey()) / total;
            weights.put(e.getKey(), w);
            points.put(e.getKey(), w * e.getValue());
            sum += w * e.getValue();
        }
        return new Result(sum, weights, points);
    }

    private static Result max(Map<Engine, Integer> scores) {
        Engine highest = scores.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        Map<Engine, Double> weights = new EnumMap<>(Engine.class);
        Map<Engine, Double> points = new EnumMap<>(Engine.class);
        scores.forEach((engine, score) -> {
            weights.put(engine, engine == highest ? 1.0 : 0.0);
            points.put(engine, engine == highest ? (double) score : 0.0);
        });
        return new Result(scores.get(highest), weights, points);
    }

    /**
     * Every engine moves the log-odds of fraud away from the prior. The steps are added, which is Bayes' theorem for
     * independent evidence, and each step is scaled by the trust in the engine because the evidence is not independent.
     */
    private static Result bayesian(RiskPolicy policy, Map<Engine, Integer> scores) {
        double prior = logit(policy.prior());
        double odds = prior;
        double up = 0;
        Map<Engine, Double> steps = new EnumMap<>(Engine.class);
        for (var e : scores.entrySet()) {
            double[][] table = policy.evidence().get(e.getKey());
            double probability = table == null ? e.getValue() / 1000.0 : interpolate(table, e.getValue());
            double step = policy.trust().get(e.getKey()) * (logit(probability) - prior);
            steps.put(e.getKey(), step);
            odds += step;
            up += Math.max(step, 0);
        }
        double score = 1000 / (1 + Math.exp(-odds));
        Map<Engine, Double> weights = new EnumMap<>(Engine.class);
        Map<Engine, Double> points = new EnumMap<>(Engine.class);
        for (var e : steps.entrySet()) {
            weights.put(e.getKey(), policy.trust().get(e.getKey()));
            points.put(e.getKey(), up == 0 ? score / steps.size() : score * Math.max(e.getValue(), 0) / up);
        }
        return new Result(score, weights, points);
    }

    private static double interpolate(double[][] table, double x) {
        if (x <= table[0][0]) {
            return table[0][1];
        }
        for (int i = 1; i < table.length; i++) {
            if (x <= table[i][0]) {
                double share = (x - table[i - 1][0]) / (table[i][0] - table[i - 1][0]);
                return table[i - 1][1] + share * (table[i][1] - table[i - 1][1]);
            }
        }
        return table[table.length - 1][1];
    }

    /** Scores of 0 and 1000 are not certainty. */
    private static double logit(double p) {
        double q = Math.clamp(p, 0.0005, 0.9995);
        return Math.log(q / (1 - q));
    }
}
