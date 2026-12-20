package com.shieldpay.fraud.ruleengine.adapter.out.metrics;

import com.shieldpay.fraud.ruleengine.application.EvaluationObserver;
import com.shieldpay.fraud.rules.Rule;
import com.shieldpay.fraud.rules.Truth;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;

/** Trigger rate and cost of every rule (p.32), as Prometheus metrics. */
public final class MicrometerObserver implements EvaluationObserver {

    private final MeterRegistry metrics;

    public MicrometerObserver(MeterRegistry metrics) {
        this.metrics = metrics;
    }

    @Override
    public void ruleEvaluated(Rule rule, Truth result, long nanos, boolean shadow) {
        metrics.timer("rule_evaluation", "rule", rule.id(), "version", Integer.toString(rule.version()), "mode", shadow ? "shadow" : "active", "result", result.name())
                .record(Duration.ofNanos(nanos));
        if (nanos > rule.maxNanos()) {
            metrics.counter("rule_over_budget_total", "rule", rule.id()).increment();
        }
    }

    @Override
    public void degraded() {
        metrics.counter("rule_engine_degraded_total").increment();
    }

    @Override
    public void shadowDropped() {
        metrics.counter("rule_shadow_dropped_total").increment();
    }
}
