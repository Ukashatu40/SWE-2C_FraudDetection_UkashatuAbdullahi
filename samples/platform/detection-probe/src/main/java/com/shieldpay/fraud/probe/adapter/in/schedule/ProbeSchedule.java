package com.shieldpay.fraud.probe.adapter.in.schedule;

import com.shieldpay.fraud.probe.application.RunProbe;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;

/** Starts a round at a fixed interval. A round that fails does not stop the next one; the alert DetectionProbeSilent notices. */
public final class ProbeSchedule implements AutoCloseable {

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("probe").factory());

    public ProbeSchedule(RunProbe probe, Duration every) {
        timer.scheduleWithFixedDelay(() -> {
            try {
                probe.run();
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(ProbeSchedule.class).error("the round failed", e);
            }
        }, 0, every.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        timer.shutdownNow();
    }
}
