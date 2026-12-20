package com.shieldpay.fraud.riskscoring.adapter.out.metrics;

import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.riskscoring.application.DecisionObserver;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MicrometerDecisionObserver implements DecisionObserver {

    private static final Logger LOG = LoggerFactory.getLogger(MicrometerDecisionObserver.class);

    private final MeterRegistry metrics;

    public MicrometerDecisionObserver(MeterRegistry metrics) {
        this.metrics = metrics;
    }

    @Override
    public void decided(RiskDecision d) {
        metrics.timer("decision", "action", d.getAction().name(), "profile", d.getThresholdProfileId()).record(Duration.ofNanos(d.getDecisionLatencyMicros() * 1000L));
        DistributionSummary.builder("decision_score").tag("channel", d.getChannel().name()).serviceLevelObjectives(200, 600, 800).register(metrics).record(d.getRiskScore());
        d.getDegradedComponentsList().forEach(c -> metrics.counter("decision_degraded_total", "reason", c).increment());
    }

    @Override
    public void engineError(Throwable error) {
        metrics.counter("engine_errors_total").increment();
        LOG.error("an engine call failed in an unexpected way", error);
    }
}
