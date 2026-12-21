package com.shieldpay.fraud.observe;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.slf4j.event.KeyValuePair;
import org.springframework.boot.logging.structured.StructuredLogFormatter;
import org.springframework.core.env.Environment;

/**
 * Writes one JSON object per line in the log standard of configs/observability/logging.yaml: ECS names, the mandatory fields,
 * trace.id and span.id from the OpenTelemetry agent, allowed key-value pairs, and every text masked.
 *
 * <p>Chosen with {@code logging.structured.format.console}; {@link LoggingDefaults} sets it for every service.
 */
public final class JsonLogFormatter implements StructuredLogFormatter<ILoggingEvent> {

    /** Keys the OpenTelemetry agent puts into the MDC. */
    static final String MDC_TRACE_ID = "trace_id";
    static final String MDC_SPAN_ID = "span_id";

    private final String service;
    private final String version;
    private final String environment;

    public JsonLogFormatter(Environment env) {
        this(env.getProperty("spring.application.name", "unknown"), env.getProperty("SERVICE_VERSION", env.getProperty("spring.application.version", "dev")),
                env.getProperty("SERVICE_ENVIRONMENT", "laptop"));
    }

    JsonLogFormatter(String service, String version, String environment) {
        this.service = service;
        this.version = version;
        this.environment = environment;
    }

    @Override
    public String format(ILoggingEvent event) {
        Json json = new Json();
        json.field("@timestamp", DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(event.getTimeStamp()).truncatedTo(ChronoUnit.MILLIS)));
        json.field("log.level", event.getLevel().toString());
        json.field("log.logger", event.getLoggerName());
        json.field("message", cut(Masker.mask(event.getFormattedMessage()), LogFields.MAX_MESSAGE_CHARS));
        json.field("process.thread.name", event.getThreadName());
        json.field("service.name", service);
        json.field("service.version", version);
        json.field("service.environment", environment);
        json.field("ecs.version", LogFields.ECS_VERSION);
        Map<String, String> mdc = event.getMDCPropertyMap();
        json.field("trace.id", mdc.get(MDC_TRACE_ID));
        json.field("span.id", mdc.get(MDC_SPAN_ID));
        if (event.getKeyValuePairs() != null) {
            for (KeyValuePair pair : event.getKeyValuePairs()) {
                if (LogFields.ALLOWED_KEYS.contains(pair.key) && pair.value != null) {
                    json.field(pair.key, Masker.mask(String.valueOf(pair.value)));
                }
            }
        }
        IThrowableProxy error = event.getThrowableProxy();
        if (error != null) {
            json.field("error.type", error.getClassName());
            json.field("error.message", Masker.mask(error.getMessage()));
            json.field("error.stack_trace", cut(Masker.mask(stack(error)), LogFields.MAX_STACK_CHARS));
        }
        return json.end() + "\n";
    }

    private static String stack(IThrowableProxy error) {
        StringBuilder out = new StringBuilder();
        for (IThrowableProxy e = error; e != null && out.length() < LogFields.MAX_STACK_CHARS; e = e.getCause()) {
            out.append(e == error ? "" : "Caused by: ").append(e.getClassName()).append(": ").append(e.getMessage()).append('\n');
            for (StackTraceElementProxy frame : e.getStackTraceElementProxyArray()) {
                out.append("\tat ").append(frame.getStackTraceElement()).append('\n');
            }
        }
        return out.toString();
    }

    static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max) + "...[cut]";
    }

    /** A flat JSON object; fields without a value are left out. */
    private static final class Json {
        private final StringBuilder out = new StringBuilder(256).append('{');

        void field(String name, String value) {
            if (value == null) {
                return;
            }
            if (out.length() > 1) {
                out.append(',');
            }
            quote(name);
            out.append(':');
            quote(value);
        }

        String end() {
            return out.append('}').toString();
        }

        private void quote(String s) {
            out.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            out.append(String.format("\\u%04x", (int) c));
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
            out.append('"');
        }
    }
}
