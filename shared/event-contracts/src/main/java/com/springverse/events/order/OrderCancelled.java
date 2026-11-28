package com.springverse.events.order;

import java.time.Instant;
import java.util.UUID;

public record OrderCancelled(
        UUID eventId,
        UUID orderId,
        String customerId,
        Instant occurredAt) implements OrderEvent {
}
