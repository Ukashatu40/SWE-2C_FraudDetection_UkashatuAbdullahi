package com.shieldpay.fraud.ingestion.adapter.out.metrics;

import com.shieldpay.fraud.ingestion.application.SubmissionObserver;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;

public final class MicrometerSubmissionObserver implements SubmissionObserver {

    private final MeterRegistry metrics;

    public MicrometerSubmissionObserver(MeterRegistry metrics) {
        this.metrics = metrics;
    }

    @Override
    public void finished(String result, long nanos) {
        Timer.builder("submission").tag("result", result).register(metrics).record(nanos, TimeUnit.NANOSECONDS);
    }

    /** The client id comes from a checked token, so the number of time series is the number of contracts. */
    @Override
    public void decided(String client, String action) {
        metrics.counter("client_decisions_total", "client_id", client, "action", action).increment();
    }

    @Override
    public void splitCard() {
        metrics.counter("cards_with_two_names_total").increment();
    }

    @Override
    public void missing(String component) {
        metrics.counter("enrichment_missing_total", "component", component).increment();
    }
}
