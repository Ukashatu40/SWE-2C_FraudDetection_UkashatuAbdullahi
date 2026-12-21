package com.shieldpay.fraud.probe.application;

import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.util.Optional;

/** The platform under observation. Empty when it does not answer in time. */
public interface Decisions {

    Optional<DecisionAction> decide(EnrichedTransaction payment);
}
