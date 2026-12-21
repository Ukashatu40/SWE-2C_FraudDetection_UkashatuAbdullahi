package com.shieldpay.fraud.anomaly.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;

/** The panel "Scores of 200 and more" reads these buckets. A probability of 0.01 once landed above the limit of 0.2. */
class MicrometerScoreObserverTest {

    @Test
    void scoresLandInTheBucketsOfTheirProbability() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        MicrometerScoreObserver observer = new MicrometerScoreObserver(registry);
        for (double p : new double[] {0.01, 0.1, 0.5, 0.7, 0.95}) {
            observer.scored("2026.12.1", false, p, 1_000);
        }
        String scrape = registry.scrape();
        assertThat(scrape).contains("model_score_points_bucket{mode=\"active\",version=\"2026.12.1\",le=\"200.0\"} 2");
        assertThat(scrape).contains("model_score_points_bucket{mode=\"active\",version=\"2026.12.1\",le=\"600.0\"} 3");
        assertThat(scrape).contains("model_score_points_bucket{mode=\"active\",version=\"2026.12.1\",le=\"800.0\"} 4");
    }
}
