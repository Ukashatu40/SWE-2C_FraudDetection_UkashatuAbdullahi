package com.shieldpay.fraud.anomaly.application;

import com.shieldpay.fraud.ml.Drift;
import com.shieldpay.fraud.ml.DriftWindow;
import com.shieldpay.fraud.ml.ModelScorer;
import java.util.List;
import java.util.Set;

/** Compares what the deciding model sees with what it was trained on (p.33). */
public final class DriftMonitor {

    private final String version;
    private final DriftWindow window;
    private final List<String> features;
    private final Set<String> watched;
    private final long minimum;
    private final ScoreObserver observer;

    /** {@code minimum}: with fewer transactions the result is noise and is not reported. */
    public DriftMonitor(String version, DriftWindow window, List<String> features, Set<String> watched, long minimum, ScoreObserver observer) {
        this.version = version;
        this.window = window;
        this.features = features;
        this.watched = watched;
        this.minimum = minimum;
        this.observer = observer;
    }

    void add(String version, long epochSecond, ModelScorer.Prediction p) {
        if (version.equals(this.version)) {
            window.add(epochSecond, p.input(), p.combined().beforeNovelty());
        }
    }

    /** Called every hour. */
    public void check() {
        Drift.Result result = window.compare();
        if (result.transactions() >= minimum) {
            for (int i = 0; i < result.psi().length; i++) {
                if (watched.contains(features.get(i))) {
                    observer.inputDrift(version, features.get(i), result.psi()[i]);
                }
            }
            observer.scoreDrift(version, result.ks());
        }
    }
}
