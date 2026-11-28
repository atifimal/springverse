package com.springverse.events.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderCreated(
        UUID eventId,
        UUID orderId,
        String customerId,
        BigDecimal totalAmount,
        List<Item> items,
        Instant occurredAt) implements OrderEvent {

    public record Item(String productId, int quantity, BigDecimal unitPrice) {
    }
}
