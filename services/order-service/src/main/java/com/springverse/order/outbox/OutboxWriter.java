package com.springverse.order.outbox;

import com.springverse.events.order.OrderEvent;
import com.springverse.events.order.OrderTopics;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores an event in the outbox table. {@link Propagation#MANDATORY} makes it fail loudly when called outside
 * a transaction: an outbox write that is not in the same transaction as the business change is pointless.
 */
@Component
public class OutboxWriter {

    private final OutboxRepository repository;
    private final JsonMapper jsonMapper;
    private final OutboxTracing tracing;

    public OutboxWriter(OutboxRepository repository, JsonMapper jsonMapper, OutboxTracing tracing) {
        this.repository = repository;
        this.jsonMapper = jsonMapper;
        this.tracing = tracing;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void write(OrderEvent event) {
        // writerFor(OrderEvent.class) makes Jackson add the "type" field declared on the interface.
        String payload = jsonMapper.writerFor(OrderEvent.class).writeValueAsString(event);
        repository.save(new OutboxEvent(
                event.eventId(),
                "Order",
                event.orderId().toString(),
                event.getClass().getSimpleName(),
                OrderTopics.ORDER_EVENTS,
                payload,
                tracing.currentTraceParent()));
    }
}
