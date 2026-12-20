package com.shieldpay.fraud.gateway.application;

/** Why a request is not forwarded, with the codes of google.rpc.Code and HTTP (configs/gateway/routes.yaml). */
public enum Refusal {
    INVALID(3, 400), UNAUTHENTICATED(16, 401), NOT_ALLOWED(7, 403), NOT_FOUND(5, 404), TOO_MANY(8, 429), OVERLOADED(14, 503);

    private final int code;
    private final int http;

    Refusal(int code, int http) {
        this.code = code;
        this.http = http;
    }

    public int code() {
        return code;
    }

    public int http() {
        return http;
    }
}
