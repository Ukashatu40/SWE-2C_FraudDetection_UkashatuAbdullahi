package com.shieldpay.fraud.anomaly.application;

/** Port for what operations want to know about the models. */
public interface ScoreObserver {

    void scored(String version, boolean shadow, double probability, long nanos);

    void degraded();

    void shadowDropped();

    /** Population Stability Index of one input feature. */
    void inputDrift(String version, String feature, double psi);

    /** Kolmogorov-Smirnov distance of the score distribution. */
    void scoreDrift(String version, double distance);
}
