package com.shieldpay.fraud.probe.application;

import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.util.Optional;

/** The platform under observation. Empty when it does not answer in time. */
public interface Decisions {

    /** The action, and whether an engine was missing: then the margin of a fallback decided, not the detection. */
    record Answer(DecisionAction action, boolean degraded) {

        public static Answer full(DecisionAction action) {
            return new Answer(action, false);
        }
    }

    /** The scenario is passed on so that an adapter can mark the payment as a probe (tracing, logs). */
    Optional<Answer> decide(String scenario, EnrichedTransaction payment);
}
