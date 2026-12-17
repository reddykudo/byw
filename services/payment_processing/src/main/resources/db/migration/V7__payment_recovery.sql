-- Discovery is independent of the UNKNOWN provider creation schedule.
ALTER TABLE payment_orders
    ADD COLUMN discovery_due_at timestamptz DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN discovery_version bigint NOT NULL DEFAULT 0,
    ADD COLUMN missing_event_time boolean NOT NULL DEFAULT false,
    ADD COLUMN verification_payment_id varchar(100),
    ADD COLUMN failed_revision bigint,
    ADD COLUMN checkout_revision bigint,
    ADD CONSTRAINT ck_recovery_revisions CHECK (
        failed_revision BETWEEN 1 AND payment_revision AND checkout_revision BETWEEN 1 AND payment_revision);
CREATE INDEX idx_payment_discovery_due ON payment_orders (discovery_due_at)
    WHERE status IN ('CREATED','UNKNOWN','CREATING');

CREATE INDEX idx_outbox_delivery_due ON outbox_events (next_attempt_at, created_at) WHERE status='PENDING';
CREATE INDEX idx_outbox_delivery_lease ON outbox_events (locked_until) WHERE status='PROCESSING';
