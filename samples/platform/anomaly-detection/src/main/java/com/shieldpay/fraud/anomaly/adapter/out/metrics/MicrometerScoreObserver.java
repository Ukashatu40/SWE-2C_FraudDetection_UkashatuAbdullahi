package com.shieldpay.fraud.anomaly.adapter.out.metrics;

import com.shieldpay.fraud.anomaly.application.ScoreObserver;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class MicrometerScoreObserver implements ScoreObserver {

    private final MeterRegistry metrics;
    private final Map<String, Double> drift = new ConcurrentHashMap<>();

    public MicrometerScoreObserver(MeterRegistry metrics) {
        this.metrics = metrics;
    }

    @Override
    public void scored(String version, boolean shadow, double probability, long nanos) {
        String mode = shadow ? "shadow" : "active";
        metrics.timer("model_inference", "version", version, "mode", mode).record(Duration.ofNanos(nanos));
        // In points (0 to 1000), with limits at the decisions: Micrometer does not count a fraction below 1 in its buckets,
        // so a probability of 0.01 used to land above the limit of 0.2.
        DistributionSummary.builder("model_score_points").tags("version", version, "mode", mode).serviceLevelObjectives(200, 600, 800).register(metrics).record(Math.round(probability * 1000));
    }

    @Override
    public void degraded() {
        metrics.counter("model_inputs_defaulted_total").increment();
    }

    @Override
    public void shadowDropped() {
        metrics.counter("model_shadow_dropped_total").increment();
    }

    @Override
    public void inputDrift(String version, String feature, double psi) {
        gauge("model_input_psi", version, feature, psi);
    }

    @Override
    public void scoreDrift(String version, double distance) {
        gauge("model_score_ks", version, "score", distance);
    }

    private void gauge(String name, String version, String feature, double value) {
        String key = name + version + feature;
        if (drift.put(key, value) == null) {
            Gauge.builder(name, drift, d -> d.get(key)).tags("version", version, "feature", feature).strongReference(true).register(metrics);
        }
    }
}
