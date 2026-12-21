package com.shieldpay.fraud.probe.adapter.out.metrics;

import com.shieldpay.fraud.probe.application.ProbeObserver;
import com.shieldpay.fraud.probe.application.Scenario;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * detection_probe_correct is 1 or 0 for the newest round, and NaN without an answer, which Prometheus leaves out of every comparison.
 * The gauges hold their values strongly: Micrometer keeps only a weak reference by default, and after a garbage collection
 * the gauge would read NaN, which the alert takes for "no answer".
 */
public final class MicrometerProbeObserver implements ProbeObserver {

    private static final Logger LOG = LoggerFactory.getLogger(MicrometerProbeObserver.class);

    private final MeterRegistry metrics;
    private final Clock clock;
    private final Map<String, Double> newest = new ConcurrentHashMap<>();
    private volatile double finishedAt = Double.NaN;

    public MicrometerProbeObserver(MeterRegistry metrics, Clock clock) {
        this.metrics = metrics;
        this.clock = clock;
        Gauge.builder("detection_probe_finished_timestamp_seconds", this, o -> o.finishedAt).strongReference(true).register(metrics);
    }

    @Override
    public void checked(Scenario scenario, Result result) {
        double value = switch (result) {
            case CORRECT -> 1;
            case WRONG -> 0;
            case UNANSWERED -> Double.NaN;
        };
        if (newest.put(scenario.id(), value) == null) {
            Gauge.builder("detection_probe_correct", newest, n -> n.get(scenario.id())).tags("scenario", scenario.id(), "fraud", Boolean.toString(scenario.fraud())).strongReference(true).register(metrics);
        }
        if (result != Result.CORRECT) {
            LOG.warn("scenario={} fraud={} result={}", scenario.id(), scenario.fraud(), result);
        }
    }

    @Override
    public void roundFinished() {
        finishedAt = clock.millis() / 1000.0;
    }
}
