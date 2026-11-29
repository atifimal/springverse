package com.springverse.order.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Polls the outbox table and publishes what it finds to Kafka ("polling publisher").
 *
 * <p>Delivery is <b>at least once</b>: if Kafka accepts a batch but the database commit that marks it as
 * published fails, the next poll sends the same events again. That is why every consumer drops duplicates by
 * {@code eventId}. Losing an event, on the other hand, cannot happen: it is only marked published after Kafka
 * has acknowledged it.
 *
 * <p>Each send continues the trace of the request that wrote the event ({@link OutboxTracing}).
 *
 * <p>Alternative: change data capture (Debezium) reads the outbox from PostgreSQL's WAL instead of polling.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxTracing tracing;
    private final int batchSize;

    public OutboxRelay(OutboxRepository repository,
                       KafkaTemplate<String, String> kafkaTemplate,
                       OutboxTracing tracing,
                       @Value("${app.outbox.batch-size:100}") int batchSize) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.tracing = tracing;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:500}")
    @Transactional
    public void publishPending() {
        List<OutboxEvent> batch = repository.lockNextBatch(batchSize);
        if (batch.isEmpty()) {
            return;
        }

        // Send the whole batch first, then wait once: much faster than waiting for each record in turn.
        // The order id is the record key, so all events of one order go to the same partition, in order.
        CompletableFuture<?>[] sends = batch.stream()
                .map(this::send)
                .toArray(CompletableFuture[]::new);
        try {
            CompletableFuture.allOf(sends).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            // Rolling back releases the row locks; the rows stay unpublished and are retried on the next poll.
            throw new IllegalStateException("Publishing %d outbox events failed".formatted(batch.size()), e);
        }

        batch.forEach(OutboxEvent::markPublished);
        log.debug("Published {} outbox events", batch.size());
    }

    private CompletableFuture<?> send(OutboxEvent event) {
        return tracing.continueTrace(event.getTraceParent(), "outbox publish",
                () -> kafkaTemplate.send(event.getTopic(), event.getAggregateId(), event.getPayload()));
    }
}
