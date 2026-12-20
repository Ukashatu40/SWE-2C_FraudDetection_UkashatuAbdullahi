package com.shieldpay.fraud.riskscoring.application;

import com.shieldpay.fraud.events.v1.RiskDecision;

/** Port for what operations want to know about decisions. */
public interface DecisionObserver {

    void decided(RiskDecision decision);

    void engineError(Throwable error);
}
