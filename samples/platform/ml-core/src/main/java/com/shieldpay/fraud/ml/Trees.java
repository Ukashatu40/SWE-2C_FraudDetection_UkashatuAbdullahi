package com.shieldpay.fraud.ml;

import tools.jackson.databind.JsonNode;

/**
 * The boosted trees of the supervised model, kept next to the ONNX file to calculate SHAP values.
 *
 * <p>Exact path-dependent TreeSHAP (Lundberg et al., 2018). The values add up to the raw score of the model, in log-odds.
 */
public final class Trees {

    /** Arrays are indexed by node. A leaf has {@code left = -1}. {@code cover} is the number of training rows. */
    private record Tree(int[] feature, double[] threshold, int[] left, int[] right, boolean[] missingLeft, double[] value, double[] cover, double expected, int depth) {}

    private final Tree[] trees;
    private final int features;
    private final double base;
    private final int maxDepth;

    public Trees(JsonNode root, int features) {
        this.features = features;
        this.trees = new Tree[root.size()];
        double sum = 0;
        int deepest = 0;
        for (int t = 0; t < trees.length; t++) {
            JsonNode n = root.get(t);
            int[] left = ints(n.get("left"));
            int[] right = ints(n.get("right"));
            double[] value = doubles(n.get("value"));
            double[] cover = doubles(n.get("cover"));
            int[] missing = ints(n.get("missing_left"));
            boolean[] missingLeft = new boolean[missing.length];
            for (int i = 0; i < missing.length; i++) {
                missingLeft[i] = missing[i] == 1;
            }
            double expected = 0;
            for (int i = 0; i < left.length; i++) {
                if (left[i] < 0) {
                    expected += value[i] * cover[i] / cover[0];
                }
            }
            trees[t] = new Tree(ints(n.get("feature")), doubles(n.get("threshold")), left, right, missingLeft, value, cover, expected, depth(left, right, 0));
            sum += expected;
            deepest = Math.max(deepest, trees[t].depth);
        }
        this.base = sum;
        this.maxDepth = deepest;
    }

    /** The mean raw score over the training data. */
    public double base() {
        return base;
    }

    public double rawScore(float[] x) {
        double sum = 0;
        for (Tree t : trees) {
            int node = 0;
            while (t.left[node] >= 0) {
                node = next(t, node, x);
            }
            sum += t.value[node];
        }
        return sum;
    }

    /** One value per feature. Together with {@link #base()} they add up to {@link #rawScore}. */
    public double[] shap(float[] x) {
        double[] phi = new double[features];
        int size = (maxDepth + 2) * (maxDepth + 3) / 2;
        Path path = new Path(new int[size], new double[size], new double[size], new double[size]);
        for (Tree t : trees) {
            recurse(t, x, phi, 0, 0, path, 0, 1, 1, -1);
        }
        return phi;
    }

    private static int next(Tree t, int node, float[] x) {
        float v = x[t.feature[node]];
        // ONNX Runtime compares in single precision. Using double here could send a value down the other branch.
        return (Float.isNaN(v) ? t.missingLeft[node] : v <= (float) t.threshold[node]) ? t.left[node] : t.right[node];
    }

    /** The features on the way to a node: share of paths that follow when the feature is unknown (zero) or known (one), and weights. */
    private record Path(int[] feature, double[] zero, double[] one, double[] weight) {}

    private static void recurse(Tree t, float[] x, double[] phi, int node, int depth, Path p, int parentAt, double zero, double one, int feature) {
        int at = parentAt + depth;
        System.arraycopy(p.feature, parentAt, p.feature, at, depth);
        System.arraycopy(p.zero, parentAt, p.zero, at, depth);
        System.arraycopy(p.one, parentAt, p.one, at, depth);
        System.arraycopy(p.weight, parentAt, p.weight, at, depth);
        extend(p, at, depth, zero, one, feature);
        if (t.left[node] < 0) {
            for (int i = 1; i <= depth; i++) {
                phi[p.feature[at + i]] += unwoundSum(p, at, depth, i) * (p.one[at + i] - p.zero[at + i]) * t.value[node];
            }
            return;
        }
        int hot = next(t, node, x);
        int cold = hot == t.left[node] ? t.right[node] : t.left[node];
        double incomingZero = 1;
        double incomingOne = 1;
        int seen = 1;
        while (seen <= depth && p.feature[at + seen] != t.feature[node]) {
            seen++;
        }
        if (seen <= depth) {
            incomingZero = p.zero[at + seen];
            incomingOne = p.one[at + seen];
            unwind(p, at, depth, seen);
            depth--;
        }
        recurse(t, x, phi, hot, depth + 1, p, at, incomingZero * t.cover[hot] / t.cover[node], incomingOne, t.feature[node]);
        recurse(t, x, phi, cold, depth + 1, p, at, incomingZero * t.cover[cold] / t.cover[node], 0, t.feature[node]);
    }

    private static void extend(Path p, int at, int depth, double zero, double one, int feature) {
        p.feature[at + depth] = feature;
        p.zero[at + depth] = zero;
        p.one[at + depth] = one;
        p.weight[at + depth] = depth == 0 ? 1 : 0;
        for (int i = depth - 1; i >= 0; i--) {
            p.weight[at + i + 1] += one * p.weight[at + i] * (i + 1) / (depth + 1);
            p.weight[at + i] = zero * p.weight[at + i] * (depth - i) / (depth + 1);
        }
    }

    private static void unwind(Path p, int at, int depth, int index) {
        double one = p.one[at + index];
        double zero = p.zero[at + index];
        double next = p.weight[at + depth];
        for (int i = depth - 1; i >= 0; i--) {
            if (one != 0) {
                double old = p.weight[at + i];
                p.weight[at + i] = next * (depth + 1) / ((i + 1) * one);
                next = old - p.weight[at + i] * zero * (depth - i) / (depth + 1);
            } else {
                p.weight[at + i] = p.weight[at + i] * (depth + 1) / (zero * (depth - i));
            }
        }
        for (int i = index; i < depth; i++) {
            p.feature[at + i] = p.feature[at + i + 1];
            p.zero[at + i] = p.zero[at + i + 1];
            p.one[at + i] = p.one[at + i + 1];
        }
    }

    private static double unwoundSum(Path p, int at, int depth, int index) {
        double one = p.one[at + index];
        double zero = p.zero[at + index];
        double next = p.weight[at + depth];
        double total = 0;
        for (int i = depth - 1; i >= 0; i--) {
            if (one != 0) {
                double w = next * (depth + 1) / ((i + 1) * one);
                total += w;
                next = p.weight[at + i] - w * zero * (depth - i) / (depth + 1);
            } else {
                total += p.weight[at + i] / (zero * (depth - i) / (depth + 1));
            }
        }
        return total;
    }

    private static int depth(int[] left, int[] right, int node) {
        return left[node] < 0 ? 0 : 1 + Math.max(depth(left, right, left[node]), depth(left, right, right[node]));
    }

    private static int[] ints(JsonNode array) {
        int[] result = new int[array.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = array.get(i).asInt();
        }
        return result;
    }

    private static double[] doubles(JsonNode array) {
        double[] result = new double[array.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = array.get(i).asDouble();
        }
        return result;
    }
}
