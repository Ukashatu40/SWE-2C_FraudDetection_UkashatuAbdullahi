package com.shieldpay.fraud.graphanalysis.adapter.out.metrics;

import com.shieldpay.fraud.graph.GraphScorer.Findings;
import com.shieldpay.fraud.graphanalysis.application.GraphObserver;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class MicrometerGraphObserver implements GraphObserver {

    private final MeterRegistry metrics;
    private final Map<String, Double> gauges = new ConcurrentHashMap<>();

    public MicrometerGraphObserver(MeterRegistry metrics) {
        this.metrics = metrics;
    }

    @Override
    public void analysed(Findings f, boolean degraded) {
        DistributionSummary.builder("graph_score").serviceLevelObjectives(200, 600, 800).register(metrics).record(f.score());
        f.matches().forEach(m -> metrics.counter("graph_template_matches_total", "template", m.getTemplateId()).increment());
        if (f.usedByFraudsterBefore()) {
            metrics.counter("graph_compromised_cards_seen_total").increment();
        }
        if (degraded) {
            metrics.counter("graph_analysis_degraded_total").increment();
        }
    }

    @Override
    public void updated(String topic, int events, Duration lag) {
        metrics.counter("graph_events_applied_total", "topic", topic).increment(events);
        metrics.timer("graph_update_lag", "topic", topic).record(lag.isNegative() ? Duration.ZERO : lag);
    }

    @Override
    public void rejected(String topic) {
        metrics.counter("graph_events_rejected_total", "topic", topic).increment();
    }

    @Override
    public void refreshed(double modularity, int communities, int suspicious) {
        gauge("graph_modularity", modularity);
        gauge("graph_communities", communities);
        gauge("graph_communities_suspicious", suspicious);
        gauge("graph_communities_refreshed_seconds", System.currentTimeMillis() / 1000.0);
    }

    @Override
    public void pruned(long edges) {
        metrics.counter("graph_edges_pruned_total").increment(edges);
    }

    @Override
    public void repaired(int checked, int incomplete) {
        metrics.counter("graph_reconciled_total").increment(checked);
        metrics.counter("graph_reconciled_incomplete_total").increment(incomplete);
    }

    private void gauge(String name, double value) {
        if (gauges.put(name, value) == null) {
            Gauge.builder(name, gauges, g -> g.get(name)).strongReference(true).register(metrics);
        }
    }
}
