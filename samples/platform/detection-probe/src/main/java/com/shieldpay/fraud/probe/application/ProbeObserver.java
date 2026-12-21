package com.shieldpay.fraud.probe.application;

public interface ProbeObserver {

    /** CORRECT: an attack was not approved, or the honest payment was. UNANSWERED is a failure of the pipeline and has its own alerts. */
    enum Result { CORRECT, WRONG, UNANSWERED }

    void checked(Scenario scenario, Result result);

    void roundFinished();
}
