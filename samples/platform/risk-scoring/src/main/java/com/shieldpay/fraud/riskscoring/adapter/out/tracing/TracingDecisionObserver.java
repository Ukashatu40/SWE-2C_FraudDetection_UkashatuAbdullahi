package com.shieldpay.fraud.riskscoring.adapter.out.tracing;

import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.observe.SpanAttributes;
import com.shieldpay.fraud.riskscoring.application.DecisionObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Puts the decision on the span of the request (the tail sampler keeps every trace that is not an approval) and writes the
 * log lines of configs/observability/logging.yaml per_transaction: one INFO per step-up, review or decline, one WARN per
 * degraded decision. Then hands on to the next observer.
 */
public final class TracingDecisionObserver implements DecisionObserver {

    private static final Logger LOG = LoggerFactory.getLogger(TracingDecisionObserver.class);

    private final DecisionObserver next;

    public TracingDecisionObserver(DecisionObserver next) {
        this.next = next;
    }

    @Override
    public void decided(RiskDecision d) {
        SpanAttributes.set(SpanAttributes.TRANSACTION_ID, d.getTransactionId());
        SpanAttributes.set(SpanAttributes.DECISION_ACTION, d.getAction().name());
        SpanAttributes.set(SpanAttributes.RISK_SCORE, d.getRiskScore());
        SpanAttributes.set(SpanAttributes.DECISION_DEGRADED, d.getDegraded());
        SpanAttributes.set(SpanAttributes.DECISION_MISSING, d.getDegradedComponentsList());
        SpanAttributes.set(SpanAttributes.STRATEGY, d.getStrategy().name());
        if (d.getDegraded()) {
            LOG.atWarn().addKeyValue("event.action", "decision-degraded").addKeyValue("fraud.transaction_id", d.getTransactionId())
                    .addKeyValue("fraud.decision.action", d.getAction().name()).log("decided without {}: score {}, reasons {}", String.join(", ", d.getDegradedComponentsList()), d.getRiskScore(), String.join(", ", d.getReasonCodesList()));
        } else if (d.getAction() != DecisionAction.DECISION_ACTION_AUTO_APPROVE) {
            LOG.atInfo().addKeyValue("event.action", "decision").addKeyValue("fraud.transaction_id", d.getTransactionId())
                    .addKeyValue("fraud.decision.action", d.getAction().name()).log("score {}, reasons {}", d.getRiskScore(), String.join(", ", d.getReasonCodesList()));
        }
        next.decided(d);
    }

    @Override
    public void engineError(Throwable error) {
        next.engineError(error);
    }
}
