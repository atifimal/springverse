package com.springverse.analytics.ingest;

import com.springverse.analytics.ingest.OrderEventRows.EventRow;
import com.springverse.analytics.ingest.OrderEventRows.ItemRow;
import com.springverse.analytics.ingest.OrderEventRows.Rows;
import com.springverse.events.order.OrderEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Writes events to ClickHouse in batches.
 *
 * <p><b>Why batches matter.</b> Every INSERT creates a new "part" (a set of files) on disk, which background
 * merges later combine. Thousands of tiny inserts per second create parts faster than they can be merged, and
 * ClickHouse eventually refuses inserts ("too many parts"). The rule of thumb: fewer, larger inserts, e.g. one
 * per second with thousands of rows. {@code JdbcTemplate.batchUpdate} with the JDBC v2 driver sends the whole
 * batch as a single {@code INSERT ... VALUES (...), (...)} statement. When the client cannot batch, ClickHouse's
 * {@code async_insert} setting can buffer on the server side instead.
 *
 * <p><b>No transactions.</b> ClickHouse has no multi-statement transactions, so there is no {@code @Transactional}
 * here. If the items insert fails after the events insert succeeded, the whole Kafka batch is retried and the
 * events are inserted again. ReplacingMergeTree removes those duplicates.
 */
@Component
public class ClickHouseWriter {

    private static final Logger log = LoggerFactory.getLogger(ClickHouseWriter.class);

    private static final String INSERT_EVENT = """
            INSERT INTO order_events (event_id, event_type, order_id, customer_id, total_amount, item_count, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)""";

    private static final String INSERT_ITEM = """
            INSERT INTO order_items (event_id, line_no, order_id, customer_id, product_id, quantity, unit_price, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)""";

    private final JdbcTemplate jdbc;

    public ClickHouseWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void write(List<? extends OrderEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        Rows rows = OrderEventRows.of(events);

        // Instant is sent by the driver as fromUnixTimestamp64Nano(...), independent of any time zone setting.
        jdbc.batchUpdate(INSERT_EVENT, rows.events(), rows.events().size(), (ps, row) -> {
            EventRow r = row;
            ps.setObject(1, r.eventId());
            ps.setString(2, r.eventType());
            ps.setObject(3, r.orderId());
            ps.setString(4, r.customerId());
            ps.setBigDecimal(5, r.totalAmount());
            ps.setInt(6, r.itemCount());
            ps.setObject(7, r.occurredAt());
        });

        if (!rows.items().isEmpty()) {
            jdbc.batchUpdate(INSERT_ITEM, rows.items(), rows.items().size(), (ps, row) -> {
                ItemRow r = row;
                ps.setObject(1, r.eventId());
                ps.setInt(2, r.lineNo());
                ps.setObject(3, r.orderId());
                ps.setString(4, r.customerId());
                ps.setString(5, r.productId());
                ps.setInt(6, r.quantity());
                ps.setBigDecimal(7, r.unitPrice());
                ps.setObject(8, r.occurredAt());
            });
        }
        log.info("Wrote {} events and {} order lines to ClickHouse", rows.events().size(), rows.items().size());
    }
}
