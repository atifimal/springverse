package com.springverse.notification.notification;

import com.springverse.events.order.OrderEvent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * Plain SQL through {@link JdbcClient}, Spring's fluent JDBC API. A good fit when the queries are few and
 * simple, or when SQL features matter more than an object model.
 */
@Repository
public class NotificationRepository {

    private final JdbcClient jdbc;

    public NotificationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * {@code ON CONFLICT DO NOTHING} on the unique {@code event_id} makes the insert itself the duplicate check:
     * it returns {@code false} when the event was already handled. No separate "exists?" query, and no race
     * between two consumers checking at the same moment.
     */
    public boolean insertIfAbsent(OrderEvent event, String message, NotificationStatus status, String error) {
        int inserted = jdbc.sql("""
                        INSERT INTO notifications (event_id, order_id, customer_id, event_type, message, status, error, created_at)
                        VALUES (:eventId, :orderId, :customerId, :eventType, :message, :status, :error, :createdAt)
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                .param("eventId", event.eventId())
                .param("orderId", event.orderId())
                .param("customerId", event.customerId())
                .param("eventType", event.getClass().getSimpleName())
                .param("message", message)
                .param("status", status.name())
                .param("error", error)
                .param("createdAt", Timestamp.from(Instant.now()))
                .update();
        return inserted == 1;
    }

    public List<Notification> findByCustomer(String customerId) {
        return jdbc.sql("SELECT * FROM notifications WHERE customer_id = :customerId ORDER BY created_at")
                .param("customerId", customerId)
                .query(Notification.class)
                .list();
    }
}
