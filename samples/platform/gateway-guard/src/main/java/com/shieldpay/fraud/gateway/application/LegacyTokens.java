package com.shieldpay.fraud.gateway.application;

import java.util.Optional;

/** Port to the identity provider. Behind the gateway every request has a token, so that only one kind of proof exists there. */
public interface LegacyTokens {

    /** A token that is valid now. Never waits: it is fetched ahead of time. */
    Optional<String> of(String clientId);
}
