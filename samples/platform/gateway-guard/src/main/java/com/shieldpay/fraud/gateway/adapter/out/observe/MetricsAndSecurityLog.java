package com.shieldpay.fraud.gateway.adapter.out.observe;

import com.shieldpay.fraud.gateway.application.Caller;
import com.shieldpay.fraud.gateway.application.Observer;
import com.shieldpay.fraud.gateway.application.RateLimiter.Tier;
import com.shieldpay.fraud.gateway.application.Refusal;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Metrics for operations and one line per refusal for security. The log "security" goes to its own index (Day 13). */
public final class MetricsAndSecurityLog implements Observer {

    private static final Logger SECURITY = LoggerFactory.getLogger("security");

    private final MeterRegistry metrics;

    public MetricsAndSecurityLog(MeterRegistry metrics) {
        this.metrics = metrics;
    }

    @Override
    public void finished(String route, String outcome, long nanos) {
        Timer.builder("gateway_check").tag("route", route).tag("outcome", outcome).register(metrics).record(nanos, TimeUnit.NANOSECONDS);
    }

    /** Only for clients with a contract. Their number is small, the number of people is not, and names of people do not belong here. */
    @Override
    public void answered(Caller caller, String route, String outcome) {
        if (caller.kind() != Caller.Kind.PERSON) {
            metrics.counter("gateway_client_requests_total", "client_id", caller.clientId(), "route", route, "outcome", outcome).increment();
        }
    }

    @Override
    public void refused(String route, Refusal reason, Optional<Caller> caller, Optional<Tier> tier, String address, String correlationId) {
        tier.ifPresent(t -> metrics.counter("gateway_rate_limited_total", "route", route, "tier", t.name()).increment());
        String event = tier.isPresent() ? "rate_limit_exceeded" : reason == Refusal.UNAUTHENTICATED ? "client_authentication_failed" : "access_denied";
        if (reason != Refusal.INVALID) {
            // Fields of the log standard (Day 13), so that the security index can be searched by them; the address is masked to /24 by the formatter.
            var line = SECURITY.atInfo().addKeyValue("event.action", event).addKeyValue("event.outcome", "failure").addKeyValue("event.reason", reason.name())
                    .addKeyValue("fraud.route", route).addKeyValue("source.ip", address).addKeyValue("http.request.id", correlationId);
            tier.ifPresent(t -> line.addKeyValue("fraud.rate_tier", t.name()));
            caller.ifPresent(c -> line.addKeyValue("fraud.account", c.account()));
            line.log("refused {}: {}", route, reason);
        }
    }

    @Override
    public void tightened(String clientId, double factor, boolean active) {
        metrics.counter("gateway_adaptive_changes_total", "active", Boolean.toString(active)).increment();
        SECURITY.atInfo().addKeyValue("event.action", "adaptive_rate_limit_tightened").addKeyValue("fraud.client_id", clientId)
                .log("limit of {} times {}, {}", clientId, factor, active ? "tightened" : "back to normal");
    }

    @Override
    public void countedLocally() {
        metrics.counter("gateway_counted_locally_total").increment();
    }

    @Override
    public void cache(boolean hit) {
        metrics.counter("gateway_answer_cache_total", "result", hit ? "hit" : "miss").increment();
    }
}
