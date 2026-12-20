package com.shieldpay.fraud.ingestion.application;

import java.util.Set;

/** Who sends the payment, from the token that the mesh has checked. */
public record Client(String id, Set<String> scopes, Set<String> markets) {

    public static final String SUBMIT = "transactions:submit";
    public static final String SEND_CARD_NUMBERS = "cards:pan";
    public static final String READ_SCORE = "risk:read";

    public boolean may(String scope) {
        return scopes.contains(scope);
    }
}
