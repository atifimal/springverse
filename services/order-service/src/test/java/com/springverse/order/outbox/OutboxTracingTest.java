package com.springverse.order.outbox;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.tracing.propagation.Propagator;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The trace survives the trip through the outbox table, with the same OpenTelemetry bridge that Spring Boot
 * configures at runtime (no exporter, nothing leaves the JVM).
 */
class OutboxTracingTest {

    // Without any span processor the SDK hands out a no-op tracer, so register one that ignores everything.
    private final io.opentelemetry.api.trace.Tracer otelTracer = SdkTracerProvider.builder()
            .addSpanProcessor(new IgnoringSpanProcessor())
            .build()
            .get("test");
    private final Tracer tracer = new OtelTracer(otelTracer, new OtelCurrentTraceContext(), event -> {
    });
    private final OutboxTracing tracing = new OutboxTracing(tracer,
            new OtelPropagator(ContextPropagators.create(W3CTraceContextPropagator.getInstance()), otelTracer));

    @Test
    void theRelayContinuesTheTraceOfTheRequestThatWroteTheEvent() {
        // While handling the request: the writer captures the current trace.
        Span request = tracer.nextSpan().name("POST /api/orders").start();
        String traceParent;
        try (Tracer.SpanInScope scope = tracer.withSpan(request)) {
            traceParent = tracing.currentTraceParent();
        } finally {
            request.end();
        }
        // version-traceId-spanId-flags; the flags say "sampled" (and, in newer OpenTelemetry, "random id").
        assertThat(traceParent).startsWith("00-%s-%s-".formatted(request.context().traceId(), request.context().spanId()));

        // Later, on the relay's thread, with no trace of its own.
        assertThat(tracer.currentSpan()).isNull();
        Span publish = tracing.continueTrace(traceParent, "outbox publish", tracer::currentSpan);

        assertThat(publish.context().traceId()).isEqualTo(request.context().traceId());
        assertThat(publish.context().parentId()).isEqualTo(request.context().spanId());
        assertThat(tracer.currentSpan()).isNull(); // the scope is closed again
    }

    @Test
    void withoutATraceNothingIsStoredAndNothingIsStarted() {
        assertThat(tracing.currentTraceParent()).isNull();
        assertThat(tracing.continueTrace(null, "outbox publish", tracer::currentSpan)).isNull();
    }

    @Test
    void withTracingSwitchedOffBothMethodsAreHarmless() {
        var noop = new OutboxTracing(Tracer.NOOP, Propagator.NOOP);

        assertThat(noop.currentTraceParent()).isNull();
        assertThat(noop.continueTrace("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01", "outbox publish", () -> "sent"))
                .isEqualTo("sent");
    }

    private static final class IgnoringSpanProcessor implements SpanProcessor {

        @Override
        public void onStart(Context parentContext, ReadWriteSpan span) {
        }

        @Override
        public boolean isStartRequired() {
            return false;
        }

        @Override
        public void onEnd(ReadableSpan span) {
        }

        @Override
        public boolean isEndRequired() {
            return false;
        }
    }
}
