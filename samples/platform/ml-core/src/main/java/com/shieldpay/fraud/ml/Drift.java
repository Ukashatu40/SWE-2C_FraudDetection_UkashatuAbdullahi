package com.shieldpay.fraud.ml;

import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Counts of model inputs and scores in the bins of the training data. Needs a fixed amount of memory and stores no
 * transaction.
 */
public final class Drift {

    /** {@code psi} has one value per feature. {@code ks} is the largest distance between the two score distributions. */
    public record Result(long transactions, double[] psi, double ks) {}

    private static final double SMALLEST_SHARE = 1e-4;

    private final ModelPackage.Reference reference;
    private final AtomicLongArray[] inputs;
    private final AtomicLongArray scores;

    public Drift(ModelPackage.Reference reference) {
        this.reference = reference;
        this.inputs = new AtomicLongArray[reference.edges().length];
        for (int i = 0; i < inputs.length; i++) {
            inputs[i] = new AtomicLongArray(reference.shares()[i].length);
        }
        this.scores = new AtomicLongArray(reference.scoreEdges().length + 1);
    }

    public void add(float[] input, double probability) {
        for (int i = 0; i < inputs.length; i++) {
            float v = input[i];
            inputs[i].incrementAndGet(Float.isNaN(v) ? inputs[i].length() - 1 : below(reference.edges()[i], v));
        }
        scores.incrementAndGet(below(reference.scoreEdges(), Ensemble.logit(probability)));
    }

    public void add(Drift other) {
        for (int i = 0; i < inputs.length; i++) {
            add(inputs[i], other.inputs[i]);
        }
        add(scores, other.scores);
    }

    private static void add(AtomicLongArray to, AtomicLongArray from) {
        for (int i = 0; i < to.length(); i++) {
            to.addAndGet(i, from.get(i));
        }
    }

    public Result compare() {
        long n = sum(scores);
        double[] psi = new double[inputs.length];
        for (int i = 0; i < psi.length && n > 0; i++) {
            psi[i] = psi(reference.shares()[i], inputs[i], n);
        }
        double ks = 0;
        long seen = 0;
        for (int i = 0; i < reference.scoreEdges().length && n > 0; i++) {
            seen += scores.get(i);
            ks = Math.max(ks, Math.abs((double) seen / n - reference.scoreCdf()[i]));
        }
        return new Result(n, psi, ks);
    }

    /** Population Stability Index: the sum of (actual - expected) * ln(actual / expected). */
    private static double psi(double[] expected, AtomicLongArray actual, long n) {
        double sum = 0;
        for (int i = 0; i < expected.length; i++) {
            double e = Math.max(expected[i], SMALLEST_SHARE);
            double a = Math.max((double) actual.get(i) / n, SMALLEST_SHARE);
            sum += (a - e) * Math.log(a / e);
        }
        return sum;
    }

    private static long sum(AtomicLongArray counts) {
        long n = 0;
        for (int i = 0; i < counts.length(); i++) {
            n += counts.get(i);
        }
        return n;
    }

    /** The number of edges below a value, which is the number of its bin. */
    private static int below(double[] edges, double v) {
        int low = 0;
        int high = edges.length;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (edges[mid] < v) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }
}
