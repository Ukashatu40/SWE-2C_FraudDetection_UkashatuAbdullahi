package com.shieldpay.fraud.gateway.application;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Counts in the memory of this pod. Used while the shared counters cannot be reached: every pod allows its share. */
public final class LocalLimiter implements RateLimiter {

    private static final int MOST_KEYS = 100_000;

    private final Map<String, SlidingWindow> windows = new HashMap<>();
    private final int pods;
    private final Clock clock;

    public LocalLimiter(int pods, Clock clock) {
        this.pods = pods;
        this.clock = clock;
    }

    @Override
    public synchronized Outcome acquire(List<Limit> limits) {
        long now = clock.millis();
        Outcome refused = null;
        for (Limit l : limits) {
            SlidingWindow w = window(l, now);
            if (refused == null && w.used(now, l.window().toMillis()) + 1 > share(l)) {
                refused = new Outcome(Optional.of(l.tier()), null, seconds(w.waitMs(now, l.window().toMillis(), share(l))));
            }
        }
        if (refused == null) {
            if (windows.size() > MOST_KEYS) {
                windows.clear(); // an attack with very many addresses; the limits of endpoint and platform start again as well
            }
            limits.forEach(l -> windows.put(l.key(), window(l, now).plusOne()));
        }
        Limit first = limits.getFirst();
        long windowMs = first.window().toMillis();
        long remaining = Math.max(0, (long) Math.floor(share(first) - window(first, now).used(now, windowMs)));
        Quota quota = new Quota(share(first), remaining, seconds(windowMs - now % windowMs));
        return refused == null ? new Outcome(Optional.empty(), quota, 0) : new Outcome(refused.refusedBy(), quota, refused.retryAfterSeconds());
    }

    private SlidingWindow window(Limit l, long now) {
        return windows.getOrDefault(l.key(), SlidingWindow.EMPTY).at(now, l.window().toMillis());
    }

    private long share(Limit l) {
        return Math.max(1, l.max() / pods);
    }

    static long seconds(long ms) {
        return Math.max(1, Math.ceilDiv(ms, 1000));
    }
}
