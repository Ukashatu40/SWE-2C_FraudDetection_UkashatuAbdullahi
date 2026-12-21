package com.shieldpay.fraud.observe;

import java.util.List;
import java.util.Set;

/** The field names of configs/observability/logging.yaml. A test keeps both lists equal. */
public final class LogFields {

    public static final List<String> MANDATORY = List.of("@timestamp", "log.level", "log.logger", "message", "process.thread.name", "service.name",
            "service.version", "service.environment", "ecs.version");

    public static final List<String> IN_A_TRACE = List.of("trace.id", "span.id");

    /** Fields a service may add with {@code LOG.atInfo().addKeyValue(name, value)}. Other keys are dropped. */
    public static final List<String> OPTIONAL = List.of("event.action", "event.outcome", "error.type", "error.message", "error.stack_trace",
            "fraud.transaction_id", "fraud.client_id", "fraud.decision.action", "fraud.rule_id", "fraud.model_version", "fraud.scenario",
            "event.reason", "source.ip", "http.request.id", "fraud.route", "fraud.rate_tier", "fraud.account");

    public static final String ECS_VERSION = "8.11";
    public static final int MAX_MESSAGE_CHARS = 2000;
    public static final int MAX_STACK_CHARS = 8000;

    static final Set<String> ALLOWED_KEYS = Set.copyOf(OPTIONAL);

    private LogFields() {}
}
