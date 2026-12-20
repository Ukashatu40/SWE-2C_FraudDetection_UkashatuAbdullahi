package com.shieldpay.fraud.gateway.application;

import java.util.List;

/**
 * Shared counters first, local ones when the store does not answer. A limiter that refuses everything would turn an outage
 * of a counter into an outage of all payments. One that allows everything would invite an attack at that moment.
 */
public final class ResilientLimiter implements RateLimiter {

    private final SharedCounters shared;
    private final RateLimiter local;
    private final Observer observer;

    public ResilientLimiter(SharedCounters shared, RateLimiter local, Observer observer) {
        this.shared = shared;
        this.local = local;
        this.observer = observer;
    }

    @Override
    public Outcome acquire(List<Limit> limits) {
        return shared.acquire(limits).orElseGet(() -> {
            observer.countedLocally();
            return local.acquire(limits);
        });
    }
}
