package com.springverse.order.outbox;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Carries the trace across the outbox table.
 *
 * <p>Tracing follows a request through threads, HTTP calls and Kafka records automatically, but not through a
 * database row: the relay publishes the event later, on a scheduler thread, with no trace of its own. The
 * consumers' spans would then start a new trace, cut off from the HTTP request that created the order.
 *
 * <p>So the writer stores the current trace context in the row, as a W3C {@code traceparent} value
 * ({@code 00-<trace id>-<span id>-<flags>}), and the relay continues that trace when it publishes. In Jaeger the
 * whole story is then one trace: {@code POST /api/orders} → {@code outbox publish} → Kafka send → each consumer.
 *
 * <p>Without a tracer (tracing switched off, most tests) both methods quietly do nothing.
 */
@Component
public class OutboxTracing {

    static final String TRACEPARENT = "traceparent";

    private final Tracer tracer;
    private final Propagator propagator;

    @Autowired // the constructor Spring uses; the other one is for tests
    public OutboxTracing(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        this(tracer.getIfAvailable(() -> Tracer.NOOP), propagator.getIfAvailable(() -> Propagator.NOOP));
    }

    OutboxTracing(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The current trace context as a {@code traceparent} value, or {@code null} outside a trace. */
    public String currentTraceParent() {
        TraceContext context = tracer.currentTraceContext().context();
        if (context == null) {
            return null;
        }
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(context, carrier, Map::put);
        return carrier.get(TRACEPARENT);
    }

    /**
     * Runs {@code action} in a new span that continues the stored trace, so that whatever the action traces
     * (here: the Kafka send, which puts its own {@code traceparent} header on the record) joins that trace.
     */
    public <T> T continueTrace(String traceParent, String spanName, Supplier<T> action) {
        if (traceParent == null) {
            return action.get();
        }
        Span span = propagator.extract(Map.of(TRACEPARENT, traceParent), Map::get).name(spanName).start();
        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            return action.get();
        } finally {
            span.end();
        }
    }
}
