package com.springverse.order.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

/**
 * {@code outbox_pending} in Prometheus: how many events are waiting to be published. It should hover near zero;
 * a growing value means the relay cannot reach Kafka (or cannot keep up), long before anyone notices missing
 * notifications. A gauge is read when it is scraped, so this runs one {@code count} query per scrape.
 *
 * <p>All instances share the table and report the same number, so dashboards use {@code max}, not {@code sum}.
 */
@Component
public class OutboxMetrics implements MeterBinder {

    private final OutboxRepository repository;

    public OutboxMetrics(OutboxRepository repository) {
        this.repository = repository;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("outbox.pending", repository, OutboxRepository::countByPublishedAtIsNull)
                .description("Outbox events not yet published to Kafka")
                .register(registry);
    }
}
