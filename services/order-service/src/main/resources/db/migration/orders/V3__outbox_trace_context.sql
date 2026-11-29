-- The trace context of the request that wrote the event (W3C traceparent, 55 characters), so that the relay
-- can continue the same trace when it publishes the event later. See OutboxTracing.
ALTER TABLE outbox_events ADD COLUMN trace_parent VARCHAR(64);
