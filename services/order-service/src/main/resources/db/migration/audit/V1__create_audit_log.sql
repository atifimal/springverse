CREATE TABLE audit_log
(
    id          BIGSERIAL PRIMARY KEY,
    entity_type VARCHAR(64)  NOT NULL,
    entity_id   VARCHAR(64)  NOT NULL,
    action      VARCHAR(32)  NOT NULL,
    details     VARCHAR(1024),
    occurred_at TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_audit_entity ON audit_log (entity_type, entity_id, occurred_at);
