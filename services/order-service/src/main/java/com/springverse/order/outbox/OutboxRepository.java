package com.springverse.order.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

/**
 * An orders-datasource repository: {@code OrdersDataSourceConfig} scans this package too, because the outbox
 * table must live in the same database as the orders for the shared transaction to work.
 */
public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * {@code FOR UPDATE SKIP LOCKED} locks the rows this call returns and makes other callers skip them.
     * With several order-service instances running, each relay picks a different batch instead of all of them
     * publishing the same events.
     */
    @Query(value = """
            SELECT * FROM outbox_events
            WHERE published_at IS NULL
            ORDER BY created_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> lockNextBatch(int limit);

    /** Uses the partial index on unpublished rows, so it stays cheap. */
    long countByPublishedAtIsNull();
}
