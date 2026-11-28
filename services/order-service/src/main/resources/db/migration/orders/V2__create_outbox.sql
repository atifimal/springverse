-- Transactional Outbox: events are written here in the same transaction as the order change,
-- and OutboxRelay publishes them to Kafka afterwards.
CREATE TABLE outbox_events
(
    id             UUID PRIMARY KEY,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id   VARCHAR(64) NOT NULL,
    event_type     VARCHAR(64) NOT NULL,
    topic          VARCHAR(128) NOT NULL,
    payload        TEXT        NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    published_at   TIMESTAMPTZ
);

-- The relay only ever looks at unpublished rows, oldest first. A partial index keeps that lookup small
-- no matter how many published rows pile up.
CREATE INDEX idx_outbox_unpublished ON outbox_events (created_at) WHERE published_at IS NULL;
