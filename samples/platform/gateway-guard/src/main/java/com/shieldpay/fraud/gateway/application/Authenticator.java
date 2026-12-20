package com.shieldpay.fraud.gateway.application;

import com.shieldpay.fraud.gateway.application.Caller.Kind;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Turns checked claims or an API key into a caller. */
public final class Authenticator {

    private static final String THUMBPRINT = "x5t#S256";

    private final Clients clients;
    private final Clock clock;

    public Authenticator(Clients clients, Clock clock) {
        this.clients = clients;
        this.clock = clock;
    }

    /** Empty when the credentials are missing or wrong. The caller does not learn which. */
    Optional<Caller> authenticate(Inbound r) {
        if (r.tokenSent()) {
            return fromToken(r);
        }
        return r.apiKey().flatMap(key -> clients.withKey(key, r.address(), LocalDate.now(clock)))
                .map(c -> new Caller(Kind.LEGACY, c.id(), c.id(), Set.of("transactions:submit"), c.markets()));
    }

    /** A machine has a client id, a person has roles (docs/05-apis/auth.md). A token bound to a certificate is worth nothing without it. */
    private static Optional<Caller> fromToken(Inbound r) {
        Map<String, Object> claims = r.claims();
        String subject = text(claims, "sub");
        String client = text(claims, "client_id");
        boolean person = claims.get("roles") instanceof Collection<?> roles && !roles.isEmpty();
        Optional<String> bound = boundTo(claims);
        if (subject.isEmpty() || !person && client.isEmpty() || bound.isPresent() && !bound.equals(r.certificate())) {
            return Optional.empty();
        }
        return Optional.of(new Caller(person ? Kind.PERSON : Kind.MACHINE, client, subject, words(claims.get("scope")), words(claims.get("markets"))));
    }

    /** RFC 8705: the token names the certificate that has to come with it. */
    static Optional<String> boundTo(Map<String, Object> claims) {
        return claims.get("cnf") instanceof Map<?, ?> cnf && cnf.get(THUMBPRINT) instanceof String print ? Optional.of(print) : Optional.empty();
    }

    private static String text(Map<String, Object> claims, String name) {
        return claims.get(name) instanceof String s ? s.strip() : "";
    }

    private static Set<String> words(Object claim) {
        return switch (claim) {
            case String s when !s.isBlank() -> Set.copyOf(Set.of(s.strip().split(" +")).stream().collect(Collectors.toSet()));
            case Collection<?> c -> c.stream().map(String::valueOf).collect(Collectors.toUnmodifiableSet());
            case null, default -> Set.of();
        };
    }
}
