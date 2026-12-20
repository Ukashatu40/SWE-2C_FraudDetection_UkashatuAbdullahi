package com.shieldpay.fraud.gateway.application;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** One entry of configs/gateway/routes.yaml. */
public record Route(String id, String method, Pattern path, Set<String> schemes, Set<String> scopes, Optional<ExtraScope> extraScope, boolean hasBody) {

    /** A query parameter that needs one more scope. {@code parameter} in both spellings that the transcoder accepts. */
    public record ExtraScope(Set<String> parameter, String scope) {}

    boolean matches(Inbound r) {
        return method.equals(r.method()) && path.matcher(r.path()).matches();
    }

    /** Anything but a plain "false" counts as a wish for the protected part, whatever the transcoder makes of it. */
    Optional<String> missingScope(Caller caller, String query) {
        for (String scope : scopes) {
            if (!caller.scopes().contains(scope)) {
                return Optional.of(scope);
            }
        }
        return extraScope.filter(x -> !caller.scopes().contains(x.scope()) && asks(query, x.parameter())).map(ExtraScope::scope);
    }

    private static boolean asks(String query, Set<String> names) {
        for (String pair : query.split("&")) {
            int at = pair.indexOf('=');
            String name = at < 0 ? pair : pair.substring(0, at);
            if (names.contains(decode(name)) && !(at >= 0 && pair.substring(at + 1).equals("false"))) {
                return true;
            }
        }
        return false;
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }
}
