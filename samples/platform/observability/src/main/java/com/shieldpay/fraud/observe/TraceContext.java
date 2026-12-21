package com.shieldpay.fraud.observe;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanId;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceId;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * The trace context as a W3C traceparent string, for places the agent cannot see: a row of the outbox is written in the
 * request and sent to Kafka later by another thread. Stored with the row, it puts the event back into the payment's trace.
 */
public final class TraceContext {

    private static final W3CTraceContextPropagator W3C = W3CTraceContextPropagator.getInstance();
    private static final String TRACEPARENT = "traceparent";

    private static final TextMapGetter<Map<String, String>> GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Map<String, String> carrier) {
            return carrier.keySet();
        }

        @Override
        public String get(Map<String, String> carrier, String key) {
            return carrier == null ? null : carrier.get(key);
        }
    };

    private TraceContext() {}

    /** traceparent of the current span, or null outside a trace. */
    public static String traceparent() {
        return traceparent(Context.current());
    }

    static String traceparent(Context context) {
        Map<String, String> carrier = new HashMap<>();
        W3C.inject(context, carrier, Map::put);
        return carrier.get(TRACEPARENT);
    }

    /** Trace id of the current span, or "" outside a trace (the value of header.trace_id of an event). */
    public static String traceId() {
        SpanContext span = Span.current().getSpanContext();
        return span.isValid() ? span.getTraceId() : "";
    }

    /** Makes a stored traceparent the current context until the scope is closed. Null or invalid: the current context stays. */
    public static Scope resume(String traceparent) {
        if (traceparent == null || traceparent.isEmpty()) {
            return Scope.noop();
        }
        Context context = W3C.extract(Context.current(), Map.of(TRACEPARENT, traceparent), GETTER);
        return Span.fromContext(context).getSpanContext().isValid() ? context.makeCurrent() : Scope.noop();
    }

    /**
     * Work that belongs to no payment, such as a polling loop: its spans are not recorded, so it starts no traces. Inside it,
     * {@link #resume} still puts a single piece of work back into its payment's trace. A random parent that is not sampled
     * makes the sampler of the agent (parentbased_always_on) drop the children.
     */
    public static Scope untraced() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        SpanContext none = SpanContext.create(TraceId.fromLongs(random.nextLong(), random.nextLong() | 1), SpanId.fromLong(random.nextLong() | 1), TraceFlags.getDefault(), TraceState.getDefault());
        return Context.root().with(Span.wrap(none)).makeCurrent();
    }

    /**
     * Runs the work in a new span that is a child of the current one, or the root of a new trace. For work that no request
     * starts, such as a scheduled probe. Without the agent the span is a no-op.
     */
    public static <T> T inSpan(String instrumentation, String name, Map<String, String> attributes, Supplier<T> work) {
        Span span = GlobalOpenTelemetry.getTracer(instrumentation).spanBuilder(name).startSpan();
        attributes.forEach(span::setAttribute);
        try (Scope scope = span.makeCurrent()) {
            return work.get();
        } catch (RuntimeException e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR);
            throw e;
        } finally {
            span.end();
        }
    }

    /** For tests: the fields of a traceparent. */
    static List<String> parts(String traceparent) {
        return List.of(traceparent.split("-"));
    }
}
