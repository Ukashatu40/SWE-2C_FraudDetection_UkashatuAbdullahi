package com.shieldpay.fraud.ingestion.application;

/** Told about every submission, for metrics. */
public interface SubmissionObserver {

    void finished(String result, long nanos);

    /** The card had two names before its values appeared together (see CardIdentity). */
    void splitCard();

    void missing(String component);
}
