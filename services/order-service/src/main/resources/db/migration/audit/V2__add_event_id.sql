-- Audit entries are now written by a Kafka consumer. Kafka delivers at least once, so the same event can
-- arrive twice; the unique event id makes the second insert fail instead of creating a duplicate row.
ALTER TABLE audit_log ADD COLUMN event_id UUID;
ALTER TABLE audit_log ADD CONSTRAINT uq_audit_event UNIQUE (event_id);
