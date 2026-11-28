package com.springverse.notification.notification;

import java.time.Instant;
import java.util.UUID;

/**
 * A row of the {@code notifications} table. Read with {@code JdbcClient}, which maps the snake_case columns to
 * these record components by name; no JPA involved.
 */
public record Notification(
        Long id,
        UUID eventId,
        UUID orderId,
        String customerId,
        String eventType,
        String message,
        NotificationStatus status,
        String error,
        Instant createdAt) {
}
