package com.shieldpay.fraud.gateway.application;

import java.util.Optional;

/** Port to the answers of the last seconds [PDF p.14]. A failure is the same as "not there". */
public interface AnswerCache {

    Optional<byte[]> get(String key);

    void put(String key, byte[] answer);

    /**
     * One caller never gets the answer of another: who asks and what the caller may see are part of the key.
     */
    static String key(String client, String subject, String scopes, String markets, String pathAndQuery) {
        return Clients.sha256(String.join("\n", client, subject, scopes, markets, pathAndQuery));
    }
}
