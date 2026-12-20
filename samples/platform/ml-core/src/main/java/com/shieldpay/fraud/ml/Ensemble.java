package com.shieldpay.fraud.ml;

import com.shieldpay.fraud.ml.ModelRunner.Raw;

/**
 * Combines the models of a package into one probability.
 *
 * @param strategy stacking, weighted_average or maximum
 * @param noveltyAbove a transaction stranger than this gets at least {@code noveltyFloor}
 */
public record Ensemble(String strategy, double stackSupervised, double stackUnsupervised, double stackIntercept, double weightSupervised, double weightUnsupervised,
                       double[] supervisedCalibration, double[] unsupervisedCalibration, double noveltyAbove, double noveltyFloor) {

    /** {@code beforeNovelty} is what the drift monitor watches, because the floor would hide a shift. */
    public record Combined(double probability, double beforeNovelty, boolean novel, double supervised, double unsupervised) {}

    public Combined combine(Raw raw) {
        double supervised = sigmoid(supervisedCalibration[0] * raw.supervised() + supervisedCalibration[1]);
        double unsupervised = sigmoid(unsupervisedCalibration[0] * raw.unsupervised() + unsupervisedCalibration[1]);
        double p = switch (strategy) {
            case "stacking" -> sigmoid(stackSupervised * raw.supervised() + stackUnsupervised * raw.unsupervised() + stackIntercept);
            case "weighted_average" -> weightSupervised * supervised + weightUnsupervised * unsupervised;
            case "maximum" -> Math.max(supervised, unsupervised);
            default -> throw new IllegalArgumentException("unknown ensemble strategy " + strategy);
        };
        boolean novel = raw.unsupervised() > noveltyAbove;
        return new Combined(novel ? Math.max(p, noveltyFloor) : p, p, novel, supervised, unsupervised);
    }

    static double sigmoid(double z) {
        return 1 / (1 + Math.exp(-z));
    }

    static double logit(double p) {
        double q = Math.clamp(p, 1e-9, 1 - 1e-9);
        return Math.log(q / (1 - q));
    }
}
