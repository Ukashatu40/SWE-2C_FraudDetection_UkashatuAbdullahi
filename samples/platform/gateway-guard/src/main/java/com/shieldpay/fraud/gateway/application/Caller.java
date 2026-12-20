package com.shieldpay.fraud.gateway.application;

import java.util.Set;

/** Who sends the request, after the credentials were checked. */
public record Caller(Kind kind, String clientId, String subject, Set<String> scopes, Set<String> markets) {

    /** The scheme is its name in configs/gateway/routes.yaml. */
    public enum Kind {
        MACHINE("oauth2_client_credentials"), PERSON("oidc_jwt"), LEGACY("api_key_legacy");

        private final String scheme;

        Kind(String scheme) {
            this.scheme = scheme;
        }

        public String scheme() {
            return scheme;
        }
    }

    /** Whose limit this is: the contract of a client, or one person. */
    public String account() {
        return kind == Kind.PERSON ? subject : clientId;
    }
}
