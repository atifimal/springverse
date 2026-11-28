CREATE TABLE notifications
(
    id          BIGSERIAL PRIMARY KEY,
    -- One row per Kafka event: the unique constraint is what makes the consumer idempotent.
    event_id    UUID          NOT NULL UNIQUE,
    order_id    UUID          NOT NULL,
    customer_id VARCHAR(64)   NOT NULL,
    event_type  VARCHAR(64)   NOT NULL,
    message     VARCHAR(512)  NOT NULL,
    status      VARCHAR(16)   NOT NULL,
    error       VARCHAR(1024),
    created_at  TIMESTAMPTZ   NOT NULL
);

CREATE INDEX idx_notifications_customer ON notifications (customer_id, created_at);
