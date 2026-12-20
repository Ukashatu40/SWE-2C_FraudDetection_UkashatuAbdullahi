package com.shieldpay.fraud.gateway.application;

import java.util.Map;
import java.util.Optional;

/**
 * A request as the proxy saw it. {@code claims} is empty unless the proxy has checked the signature, issuer, audience
 * and dates of the token. {@code certificate} is the SHA-256 thumbprint of a client certificate that the proxy accepted.
 */
public record Inbound(String method, String path, String query, String address, String correlationId, boolean tokenSent, Map<String, Object> claims, Optional<String> apiKey, Optional<String> certificate, byte[] body) {

    /** Never the body or a key: this text may end in a log. */
    @Override
    public String toString() {
        return method + " " + correlationId;
    }
}
