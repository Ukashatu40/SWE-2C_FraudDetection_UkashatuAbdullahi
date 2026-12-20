package com.shieldpay.fraud.gateway.application;

import com.shieldpay.fraud.gateway.application.RateLimiter.Limit;
import com.shieldpay.fraud.gateway.application.RateLimiter.Outcome;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** Port to the counters that all gateway pods share. */
public interface SharedCounters {

    /** Empty when the store did not answer in time. */
    Optional<Outcome> acquire(List<Limit> limits);

    /** Multiplies the adaptive limit of this key until the time is over. Every pod sees it with its next request. */
    void tighten(String key, double factor, Duration time);

    void release(String key);
}
