package com.shieldpay.fraud.ingestion.application;

/** Told about every submission, for metrics. */
public interface SubmissionObserver {

    void finished(String result, long nanos);

    /** A new decision. The share of declined payments per client is the signal for the adaptive limit of the gateway. */
    void decided(String client, String action);

    /** The card had two names before its values appeared together (see CardIdentity). */
    void splitCard();

    void missing(String component);
}
