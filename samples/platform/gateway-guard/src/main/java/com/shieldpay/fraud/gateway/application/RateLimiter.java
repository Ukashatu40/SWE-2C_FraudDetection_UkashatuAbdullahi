package com.shieldpay.fraud.gateway.application;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Counts one request against several limits at once. It is counted in all of them or in none, so a request that one limit
 * refuses does not use up the others. Otherwise one client over its limit could exhaust the limit of everybody.
 */
public interface RateLimiter {

    enum Tier { CLIENT, ADDRESS, ENDPOINT, GLOBAL }

    /** {@code adaptive}: shrinks while the client is tightened. Only the first limit of a request can be. */
    record Limit(Tier tier, String key, long max, Duration window, boolean adaptive) {}

    /** For the X-RateLimit headers. */
    record Quota(long limit, long remaining, long resetSeconds) {}

    /** The quota belongs to the first limit. */
    record Outcome(Optional<Tier> refusedBy, Quota quota, long retryAfterSeconds) {}

    Outcome acquire(List<Limit> limits);
}
