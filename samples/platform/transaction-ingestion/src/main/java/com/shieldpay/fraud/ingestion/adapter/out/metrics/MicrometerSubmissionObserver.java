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

    @Override
    public void splitCard() {
        metrics.counter("cards_with_two_names_total").increment();
    }

    @Override
    public void missing(String component) {
        metrics.counter("enrichment_missing_total", "component", component).increment();
    }
}
