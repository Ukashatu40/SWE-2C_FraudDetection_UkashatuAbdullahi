package com.shieldpay.fraud.gateway.application;

import com.shieldpay.fraud.gateway.application.RateLimiter.Limit;
import com.shieldpay.fraud.gateway.application.RateLimiter.Outcome;
import com.shieldpay.fraud.gateway.application.RateLimiter.Quota;
import com.shieldpay.fraud.gateway.application.RateLimiter.Tier;
import com.shieldpay.fraud.gateway.application.Verdict.Allowed;
import com.shieldpay.fraud.gateway.application.Verdict.Refused;
import java.util.List;
import java.util.Optional;

/**
 * Decides about one request, in this order: who is it, how many requests has it sent, may it do this, is the body right.
 * The limits come second, so that refused and wrong requests of a client count as well.
 */
public final class AdmitRequest {

    static final String SEND_CARD_NUMBERS = "cards:pan";

    private final List<Route> routes;
    private final Authenticator authenticator;
    private final Clients clients;
    private final Contracts contracts;
    private final RateLimiter limiter;
    private final RequestSchemas schemas;
    private final LegacyTokens tokens;
    private final Observer observer;

    public AdmitRequest(List<Route> routes, Authenticator authenticator, Clients clients, Contracts contracts, RateLimiter limiter, RequestSchemas schemas, LegacyTokens tokens, Observer observer) {
        this.routes = List.copyOf(routes);
        this.authenticator = authenticator;
        this.clients = clients;
        this.contracts = contracts;
        this.limiter = limiter;
        this.schemas = schemas;
        this.tokens = tokens;
        this.observer = observer;
    }

    public Verdict admit(Inbound r) {
        long start = System.nanoTime();
        String route = "none";
        String outcome = "ERROR";
        try {
            Optional<Route> found = routes.stream().filter(x -> x.matches(r)).findFirst();
            route = found.map(Route::id).orElse("none");
            Verdict verdict = found.isPresent() ? decide(found.get(), r) : anonymous(r, route, Refusal.NOT_FOUND, "no such operation");
            outcome = outcome(verdict);
            return verdict;
        } finally {
            observer.finished(route, outcome, System.nanoTime() - start);
        }
    }

    private Verdict decide(Route route, Inbound r) {
        Optional<Caller> known = authenticator.authenticate(r);
        if (known.isEmpty()) {
            return anonymous(r, route.id(), Refusal.UNAUTHENTICATED, "valid credentials are required");
        }
        Verdict verdict = decide(route, r, known.get());
        observer.answered(known.get(), route.id(), outcome(verdict));
        return verdict;
    }

    private static String outcome(Verdict verdict) {
        return verdict instanceof Refused refused ? refused.reason().name() : "ALLOWED";
    }

    private Verdict decide(Route route, Inbound r, Caller caller) {
        String contract = clients.find(caller.clientId()).map(Clients.Client::contract).orElse(contracts.defaultContract());
        List<Limit> limits = contracts.of(caller, contract, route.id());
        if (limits.isEmpty()) {
            return refuse(route, r, caller, Refusal.NOT_ALLOWED, "the contract does not include this operation", Optional.empty());
        }
        Outcome count = limiter.acquire(limits);
        Optional<Quota> quota = Optional.of(count.quota());
        if (count.refusedBy().isPresent()) {
            // Over its own limit: the client has to slow down. Over the limit of all: the client did nothing wrong.
            Tier tier = count.refusedBy().get();
            Refusal reason = tier == Tier.CLIENT ? Refusal.TOO_MANY : Refusal.OVERLOADED;
            observer.refused(route.id(), reason, Optional.of(caller), count.refusedBy(), r.address(), r.correlationId());
            return new Refused(reason, tier == Tier.CLIENT ? "rate limit exceeded for client" : "too many requests from all clients, repeat later", quota, count.retryAfterSeconds());
        }
        if (!route.schemes().contains(caller.kind().scheme())) {
            return refuse(route, r, caller, Refusal.NOT_ALLOWED, "this kind of credentials is not accepted here", quota);
        }
        Optional<String> missing = route.missingScope(caller, r.query());
        if (missing.isPresent()) {
            return refuse(route, r, caller, Refusal.NOT_ALLOWED, "scope " + missing.get() + " is required", quota);
        }
        if (route.hasBody()) {
            RequestSchemas.Body body = schemas.check(route.id(), r.body());
            if (body.cardNumber() && !(caller.scopes().contains(SEND_CARD_NUMBERS) && r.certificate().isPresent() && Authenticator.boundTo(r.claims()).isPresent())) {
                return refuse(route, r, caller, Refusal.NOT_ALLOWED, "a card number needs scope cards:pan and a token that is bound to the client certificate; send a network token", quota);
            }
            if (!body.problems().isEmpty()) {
                return refuse(route, r, caller, Refusal.INVALID, String.join("; ", body.problems()), quota);
            }
        }
        if (caller.kind() != Caller.Kind.LEGACY) {
            return new Allowed(caller, route.id(), Optional.empty(), quota);
        }
        Optional<String> token = tokens.of(caller.clientId());
        return token.isPresent() ? new Allowed(caller, route.id(), token, quota) : refuse(route, r, caller, Refusal.OVERLOADED, "no token for this client at the moment, repeat later", quota);
    }

    private Verdict anonymous(Inbound r, String route, Refusal reason, String message) {
        Outcome count = limiter.acquire(contracts.anonymous(r.address()));
        Refusal result = count.refusedBy().isPresent() ? Refusal.TOO_MANY : reason;
        observer.refused(route, result, Optional.empty(), count.refusedBy(), r.address(), r.correlationId());
        return new Refused(result, result == reason ? message : "too many requests without valid credentials from this address", Optional.of(count.quota()), count.retryAfterSeconds());
    }

    private Refused refuse(Route route, Inbound r, Caller caller, Refusal reason, String message, Optional<Quota> quota) {
        observer.refused(route.id(), reason, Optional.of(caller), Optional.empty(), r.address(), r.correlationId());
        return new Refused(reason, message, quota, reason == Refusal.OVERLOADED ? 1 : 0);
    }
}
