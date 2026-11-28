package com.springverse.order.audit;

import com.springverse.events.order.OrderCancelled;
import com.springverse.events.order.OrderCreated;
import com.springverse.events.order.OrderEvent;
import com.springverse.events.order.OrderTopics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Fills the audit database from the order events on Kafka, in its own consumer group.
 *
 * <p>Before the outbox, {@code OrderService} wrote audit entries directly, in a second transaction on the
 * second database, and the two could disagree. Now an audit entry only appears for an order change that was
 * committed and published. It appears a moment later than the order (eventual consistency).
 *
 * <p><b>Idempotent consumer.</b> The same event can be delivered twice. The unique {@code event_id} column turns
 * the second insert into a constraint violation, which is caught here and ignored.
 */
@Component
public class AuditEventListener {

    private static final Logger log = LoggerFactory.getLogger(AuditEventListener.class);

    private final AuditService auditService;

    public AuditEventListener(AuditService auditService) {
        this.auditService = auditService;
    }

    @KafkaListener(topics = OrderTopics.ORDER_EVENTS, groupId = "order-audit")
    public void on(OrderEvent event) {
        // Exhaustive switch over a sealed interface: adding a new event type breaks the build here until handled.
        var entry = switch (event) {
            case OrderCreated created -> new AuditEntry(event.eventId(), "Order", event.orderId().toString(),
                    "CREATED", "customer=%s total=%s".formatted(created.customerId(), created.totalAmount()));
            case OrderCancelled cancelled -> new AuditEntry(event.eventId(), "Order", event.orderId().toString(),
                    "CANCELLED", null);
        };

        try {
            auditService.record(entry);
        } catch (DataIntegrityViolationException duplicate) {
            log.info("Event {} was already audited, skipping", event.eventId());
        }
    }
}
