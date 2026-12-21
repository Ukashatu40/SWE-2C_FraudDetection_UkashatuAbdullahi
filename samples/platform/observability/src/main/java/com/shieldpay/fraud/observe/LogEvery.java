package com.shieldpay.fraud.observe;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * At most one log line per key and period, with the number of events since the last line. A dependency that is down
 * would otherwise write one line per payment: 3,000 lines a second at the design peak.
 */
public final class LogEvery {

    private record Window(AtomicLong count, AtomicLong lastAt) {}

    private final long periodNanos;
    private final LongSupplier nanoTime;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public LogEvery(Duration period) {
        this(period, System::nanoTime);
    }

    LogEvery(Duration period, LongSupplier nanoTime) {
        this.periodNanos = period.toNanos();
        this.nanoTime = nanoTime;
    }

    /** Counts one event; returns the count to log when a line is due (the first event of a key always is). */
    public OptionalLong due(String key) {
        Window w = windows.computeIfAbsent(key, k -> new Window(new AtomicLong(), new AtomicLong(nanoTime.getAsLong() - periodNanos)));
        w.count().incrementAndGet();
        long now = nanoTime.getAsLong();
        long last = w.lastAt().get();
        if (now - last >= periodNanos && w.lastAt().compareAndSet(last, now)) {
            return OptionalLong.of(w.count().getAndSet(0));
        }
        return OptionalLong.empty();
    }
}
