package com.shieldpay.fraud.gateway.application;

import com.shieldpay.fraud.gateway.application.RateLimiter.Limit;
import com.shieldpay.fraud.gateway.application.RateLimiter.Tier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The numbers of configs/gateway/rate-limits.yaml, and which of them count for a request. */
public record Contracts(Map<String, Map<String, Rate>> contracts, String defaultContract, Rate perAddress, int ipv6Prefix, Map<String, Endpoint> endpoints, Rate global, Adaptive adaptive) {

    public record Rate(long count, Duration window) {

        public static Rate parse(String text) {
            String[] parts = text.split("/");
            long count = Long.parseLong(parts[0]);
            if (parts.length != 2 || count < 1) {
                throw new IllegalArgumentException("not a rate: " + text);
            }
            return new Rate(count, switch (parts[1]) {
                case "s" -> Duration.ofSeconds(1);
                case "min" -> Duration.ofMinutes(1);
                default -> throw new IllegalArgumentException("not a rate: " + text);
            });
        }

        Limit limit(Tier tier, String key, boolean adaptive) {
            return new Limit(tier, key, count, window, adaptive);
        }
    }

    public record Endpoint(String kind, Rate allClients, Optional<Rate> perPerson) {}

    public record Adaptive(String kind, double factor, String alert, Duration expiresAfter) {

        public Adaptive {
            if (factor <= 0 || factor >= 1) {
                throw new IllegalArgumentException("the factor must make a limit smaller without closing it: " + factor);
            }
        }
    }

    /**
     * The limits of a request with valid credentials. Its own limit comes first, because the headers of the response show
     * that one. Empty when the contract of the caller does not include this endpoint.
     */
    public List<Limit> of(Caller caller, String contract, String route) {
        Endpoint endpoint = endpoints.get(route);
        Optional<Rate> own = caller.kind() == Caller.Kind.PERSON ? endpoint.perPerson()
                : Optional.ofNullable(contracts.getOrDefault(contract, contracts.get(defaultContract)).get(endpoint.kind()));
        if (own.isEmpty()) {
            return List.of();
        }
        boolean person = caller.kind() == Caller.Kind.PERSON;
        List<Limit> limits = new ArrayList<>();
        limits.add(own.get().limit(Tier.CLIENT, person ? "person:" + route + ":" + caller.account() : clientKey(caller.clientId(), endpoint.kind()), !person && endpoint.kind().equals(adaptive.kind())));
        limits.add(endpoint.allClients().limit(Tier.ENDPOINT, "endpoint:" + route, false));
        limits.add(global.limit(Tier.GLOBAL, "global", false));
        return limits;
    }

    public List<Limit> anonymous(String address) {
        return List.of(perAddress.limit(Tier.ADDRESS, "address:" + Networks.group(address, ipv6Prefix), false));
    }

    public String adaptiveKey(String clientId) {
        return clientKey(clientId, adaptive.kind());
    }

    private static String clientKey(String clientId, String kind) {
        return "client:" + kind + ":" + clientId;
    }
}
