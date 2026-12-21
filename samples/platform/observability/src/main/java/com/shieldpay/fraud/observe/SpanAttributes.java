package com.shieldpay.fraud.observe;

import io.opentelemetry.api.trace.Span;
import java.util.List;

/**
 * Our own span attributes (configs/observability/tracing.yaml). Nothing personal: no card hash, no device, no address.
 * Without the OpenTelemetry agent the current span is a no-op and these calls cost nothing.
 */
public final class SpanAttributes {

    public static final String TRANSACTION_ID = "fraud.transaction_id";
    public static final String CLIENT_ID = "fraud.client_id";
    public static final String SUBMISSION_RESULT = "fraud.submission.result";
    public static final String DECISION_ACTION = "fraud.decision.action";
    public static final String RISK_SCORE = "fraud.risk_score";
    public static final String DECISION_DEGRADED = "fraud.decision.degraded";
    public static final String DECISION_MISSING = "fraud.decision.missing";
    public static final String STRATEGY = "fraud.strategy";
    public static final String RULE_SET_VERSION = "fraud.rule_set.version";
    public static final String RULES_TRIGGERED = "fraud.rules.triggered";
    public static final String MODEL_VERSION = "fraud.model.version";
    public static final String GRAPH_PATTERNS = "fraud.graph.patterns";
    public static final String SCENARIO = "fraud.scenario";

    public static final List<String> ALL = List.of(TRANSACTION_ID, CLIENT_ID, SUBMISSION_RESULT, DECISION_ACTION, RISK_SCORE, DECISION_DEGRADED, DECISION_MISSING,
            STRATEGY, RULE_SET_VERSION, RULES_TRIGGERED, MODEL_VERSION, GRAPH_PATTERNS, SCENARIO);

    private SpanAttributes() {}

    public static void set(String name, String value) {
        if (value != null && !value.isEmpty()) {
            Span.current().setAttribute(name, value);
        }
    }

    public static void set(String name, long value) {
        Span.current().setAttribute(name, value);
    }

    public static void set(String name, boolean value) {
        Span.current().setAttribute(name, value);
    }

    public static void set(String name, List<String> values) {
        if (!values.isEmpty()) {
            Span.current().setAttribute(name, String.join(",", values));
        }
    }
}
