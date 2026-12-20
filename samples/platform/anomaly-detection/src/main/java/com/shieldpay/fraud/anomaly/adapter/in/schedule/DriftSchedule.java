package com.shieldpay.fraud.anomaly.adapter.in.schedule;

import com.shieldpay.fraud.anomaly.application.DriftMonitor;
import org.springframework.scheduling.annotation.Scheduled;

public final class DriftSchedule {

    private final DriftMonitor monitor;

    public DriftSchedule(DriftMonitor monitor) {
        this.monitor = monitor;
    }

    @Scheduled(cron = "${anomaly-detection.drift.schedule}")
    void check() {
        monitor.check();
    }
}
