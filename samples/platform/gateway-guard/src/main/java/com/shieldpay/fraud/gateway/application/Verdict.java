package com.shieldpay.fraud.gateway.application;

import java.util.Optional;

/** The answer to the proxy. The quota is always the one of the caller, never the state of the whole platform. */
public sealed interface Verdict {

    Optional<RateLimiter.Quota> quota();

    /** {@code token}: to be sent instead of the API key. */
    record Allowed(Caller caller, String route, Optional<String> token, Optional<RateLimiter.Quota> quota) implements Verdict {}

    record Refused(Refusal reason, String message, Optional<RateLimiter.Quota> quota, long retryAfterSeconds) implements Verdict {}
}
