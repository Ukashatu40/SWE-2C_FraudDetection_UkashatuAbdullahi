package com.shieldpay.fraud.observe;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.slf4j.event.KeyValuePair;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The Java side of configs/observability: masks, log fields, span attributes and the trace context. */
class StandardTest {

    private static final Path ROOT = Path.of(System.getProperty("repo.root", "../../.."));
    private static final String CARD = "4111111111111111";

    private static JsonNode yaml(String file) throws Exception {
        return new YAMLMapper().readTree(Files.readString(ROOT.resolve("configs/observability/" + file)));
    }

    private static List<String> names(JsonNode list, String field) {
        return StreamSupport.stream(list.spliterator(), false).map(n -> n.get(field).asString()).toList();
    }

    @Test
    void everyMaskTestOfTheStandardPasses() throws Exception {
        JsonNode logging = yaml("logging.yaml");
        assertThat(Masker.ids()).containsExactlyElementsOf(names(logging.get("masks"), "id"));
        List<String> wrong = new ArrayList<>();
        for (JsonNode t : logging.get("mask_tests")) {
            String out = Masker.mask(t.get("in").asString());
            if (!out.equals(t.get("out").asString())) {
                wrong.add(t.get("in").asString() + " -> " + out);
            }
        }
        assertThat(wrong).isEmpty();
    }

    @Test
    void theFieldNamesAreThoseOfTheStandard() throws Exception {
        JsonNode logging = yaml("logging.yaml");
        assertThat(LogFields.MANDATORY).containsExactlyElementsOf(names(logging.get("mandatory"), "name"));
        assertThat(LogFields.IN_A_TRACE).containsExactlyElementsOf(names(logging.get("in_a_trace"), "name"));
        assertThat(LogFields.OPTIONAL).containsExactlyElementsOf(names(logging.get("optional"), "name"));
        assertThat(LogFields.ECS_VERSION).isEqualTo(logging.get("format").get("ecs_version").asString());
        assertThat(LogFields.MAX_MESSAGE_CHARS).isEqualTo(logging.get("format").get("max_message_chars").asInt());
        assertThat(LogFields.MAX_STACK_CHARS).isEqualTo(logging.get("format").get("max_stack_chars").asInt());
    }

    @Test
    void theSpanAttributesAreThoseOfTheStandard() throws Exception {
        assertThat(SpanAttributes.ALL).containsExactlyElementsOf(names(yaml("tracing.yaml").get("attributes"), "name"));
    }

    @Test
    void aLineHasEveryMandatoryFieldTheTraceAndNoCardNumber() {
        LoggingEvent event = new LoggingEvent("x", new LoggerContext().getLogger("com.shieldpay.Test"), Level.WARN, "refused card " + CARD + " from a@b.io", new IllegalStateException("card " + CARD), null);
        event.setMDCPropertyMap(Map.of(JsonLogFormatter.MDC_TRACE_ID, "4bf92f3577b34da6a3ce929d0e0e4736", JsonLogFormatter.MDC_SPAN_ID, "00f067aa0ba902b7", "user", "x"));
        event.addKeyValuePair(new KeyValuePair("fraud.transaction_id", "t-1"));
        event.addKeyValuePair(new KeyValuePair("card_number", CARD)); // not in the standard: dropped
        String line = new JsonLogFormatter("risk-scoring", "1.0", "laptop").format(event);

        assertThat(line).endsWith("}\n").doesNotContain(CARD).hasLineCount(1);
        JsonNode json = new JsonMapper().readTree(line);
        List<String> fields = new ArrayList<>(json.propertyNames());
        assertThat(fields).containsAll(LogFields.MANDATORY).containsAll(LogFields.IN_A_TRACE).contains("fraud.transaction_id", "error.type", "error.stack_trace");
        List<String> allowed = new ArrayList<>(LogFields.MANDATORY);
        allowed.addAll(LogFields.IN_A_TRACE);
        allowed.addAll(LogFields.OPTIONAL);
        assertThat(allowed).containsAll(fields);
        assertThat(json.get("message").asString()).isEqualTo("refused card [card] from [email]");
        assertThat(json.get("trace.id").asString()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(json.get("@timestamp").asString()).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d{3})?Z");
    }

    @Test
    void longTextIsCut() {
        LoggingEvent event = new LoggingEvent("x", new LoggerContext().getLogger("t"), Level.INFO, "a".repeat(5000), null, null);
        event.setMDCPropertyMap(Map.of());
        String message = new JsonMapper().readTree(new JsonLogFormatter("s", "1", "laptop").format(event)).get("message").asString();
        assertThat(message).hasSize(LogFields.MAX_MESSAGE_CHARS + "...[cut]".length()).endsWith("...[cut]");
    }

    @Test
    void aStoredTraceparentPutsTheWorkBackIntoItsTrace() {
        SpanContext request = SpanContext.create("4bf92f3577b34da6a3ce929d0e0e4736", "00f067aa0ba902b7", TraceFlags.getSampled(), TraceState.getDefault());
        String stored;
        try (Scope s = Context.root().with(Span.wrap(request)).makeCurrent()) {
            stored = TraceContext.traceparent();
            assertThat(TraceContext.traceId()).isEqualTo(request.getTraceId());
        }
        assertThat(stored).isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        assertThat(TraceContext.traceId()).isEmpty(); // the relay's own loop has no trace
        try (Scope s = TraceContext.resume(stored)) {
            assertThat(Span.current().getSpanContext().getTraceId()).isEqualTo(request.getTraceId());
            assertThat(Span.current().getSpanContext().isRemote()).isTrue();
        }
        try (Scope quiet = TraceContext.untraced()) { // the loop of the relay
            assertThat(Span.current().getSpanContext().isValid()).isTrue();
            assertThat(Span.current().getSpanContext().isSampled()).isFalse();
            try (Scope s = TraceContext.resume(stored)) {
                assertThat(Span.current().getSpanContext().getTraceId()).isEqualTo(request.getTraceId());
                assertThat(Span.current().getSpanContext().isSampled()).isTrue();
            }
        }
        try (Scope s = TraceContext.resume("garbage")) {
            assertThat(TraceContext.traceId()).isEmpty();
        }
    }
}
