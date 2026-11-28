package com.springverse.analytics.ingest;

import com.springverse.events.order.OrderCancelled;
import com.springverse.events.order.OrderCreated;
import com.springverse.events.order.OrderEvent;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Flattens events into rows for the two ClickHouse tables. Analytical tables are wide and flat: no nested
 * objects, no joins at query time if it can be avoided.
 */
public final class OrderEventRows {

    private OrderEventRows() {
    }

    /** A row of {@code order_events}. Cancellations carry no amount, so 0 is stored rather than NULL. */
    public record EventRow(UUID eventId, String eventType, UUID orderId, String customerId,
                           BigDecimal totalAmount, int itemCount, Instant occurredAt) {
    }

    /** A row of {@code order_items}. {@code lineNo} keeps two lines of the same product apart. */
    public record ItemRow(UUID eventId, int lineNo, UUID orderId, String customerId,
                          String productId, int quantity, BigDecimal unitPrice, Instant occurredAt) {
    }

    public record Rows(List<EventRow> events, List<ItemRow> items) {
    }

    public static Rows of(List<? extends OrderEvent> events) {
        List<EventRow> eventRows = new ArrayList<>(events.size());
        List<ItemRow> itemRows = new ArrayList<>();
        for (OrderEvent event : events) {
            switch (event) {
                case OrderCreated created -> {
                    eventRows.add(new EventRow(created.eventId(), "OrderCreated", created.orderId(), created.customerId(),
                            created.totalAmount(), created.items().size(), created.occurredAt()));
                    for (int i = 0; i < created.items().size(); i++) {
                        var item = created.items().get(i);
                        itemRows.add(new ItemRow(created.eventId(), i + 1, created.orderId(), created.customerId(),
                                item.productId(), item.quantity(), item.unitPrice(), created.occurredAt()));
                    }
                }
                case OrderCancelled cancelled -> eventRows.add(new EventRow(cancelled.eventId(), "OrderCancelled",
                        cancelled.orderId(), cancelled.customerId(), BigDecimal.ZERO, 0, cancelled.occurredAt()));
            }
        }
        return new Rows(eventRows, itemRows);
    }
}
