package com.shieldpay.fraud.gateway.application;

import com.shieldpay.fraud.gateway.application.RateLimiter.Tier;
import java.util.Optional;

/** Told about everything that operations or security want to see. Nothing that a client wrote is passed on. */
public interface Observer {

    void finished(String route, String outcome, long nanos);

    /** Answer to a request with valid credentials. Shows who reads what, and when. */
    void answered(Caller caller, String route, String outcome);

    /** The events client_authentication_failed, access_denied and rate_limit_exceeded of the event model. */
    void refused(String route, Refusal reason, Optional<Caller> caller, Optional<Tier> tier, String address, String correlationId);

    /** The event adaptive_rate_limit_tightened. */
    void tightened(String clientId, double factor, boolean active);

    void countedLocally();

    void cache(boolean hit);
}
