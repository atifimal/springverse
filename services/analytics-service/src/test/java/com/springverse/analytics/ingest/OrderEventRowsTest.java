package com.springverse.analytics.ingest;

import com.springverse.events.order.OrderCancelled;
import com.springverse.events.order.OrderCreated;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OrderEventRowsTest {

    @Test
    void anOrderCreatedEventBecomesOneEventRowAndOneRowPerItem() {
        var created = new OrderCreated(UUID.randomUUID(), UUID.randomUUID(), "c1", new BigDecimal("30.00"),
                List.of(new OrderCreated.Item("p1", 1, new BigDecimal("10.00")),
                        new OrderCreated.Item("p1", 2, new BigDecimal("10.00"))),
                Instant.parse("2026-11-01T10:00:00Z"));

        var rows = OrderEventRows.of(List.of(created));

        assertThat(rows.events()).singleElement().satisfies(row -> {
            assertThat(row.eventType()).isEqualTo("OrderCreated");
            assertThat(row.itemCount()).isEqualTo(2);
            assertThat(row.totalAmount()).isEqualByComparingTo("30.00");
        });
        // The same product twice stays two rows, told apart by line number.
        assertThat(rows.items()).extracting(OrderEventRows.ItemRow::lineNo).containsExactly(1, 2);
        assertThat(rows.items()).allSatisfy(item -> assertThat(item.occurredAt()).isEqualTo(created.occurredAt()));
    }

    @Test
    void anOrderCancelledEventHasNoAmountAndNoItems() {
        var cancelled = new OrderCancelled(UUID.randomUUID(), UUID.randomUUID(), "c1", Instant.now());

        var rows = OrderEventRows.of(List.of(cancelled));

        assertThat(rows.events()).singleElement().satisfies(row -> {
            assertThat(row.eventType()).isEqualTo("OrderCancelled");
            assertThat(row.totalAmount()).isZero();
        });
        assertThat(rows.items()).isEmpty();
    }
}
