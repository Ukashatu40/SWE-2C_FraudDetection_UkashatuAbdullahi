package com.shieldpay.fraud.ruleengine.application;

import com.shieldpay.fraud.rules.Rule;
import com.shieldpay.fraud.rules.Truth;

/** Port for what operations want to know about evaluations. */
public interface EvaluationObserver {

    void ruleEvaluated(Rule rule, Truth result, long nanos, boolean shadow);

    void degraded();

    void shadowDropped();
}
