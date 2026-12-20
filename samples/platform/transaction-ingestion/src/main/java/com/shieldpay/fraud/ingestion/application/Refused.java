package com.shieldpay.fraud.ingestion.application;

/** The payment is not accepted. The message goes to the client, so it names the field and never its value. */
public final class Refused extends RuntimeException {

    public enum Reason { INVALID, NOT_ALLOWED, UNAVAILABLE }

    private final Reason reason;

    public Refused(Reason reason, String message) {
        super(message, null, false, false);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
