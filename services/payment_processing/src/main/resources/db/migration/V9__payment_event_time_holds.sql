-- A failure on another attempt must never release a capture awaiting verified timing.
-- Existing V7 holds have no reliable payment identity. Preserve those for review.
CREATE TABLE payment_event_time_holds (
    payment_order_id uuid NOT NULL REFERENCES payment_orders(id),
    provider_payment_id varchar(100) NOT NULL CHECK (btrim(provider_payment_id) <> ''),
    expected_status varchar(10) NOT NULL CHECK (expected_status IN ('CAPTURED', 'FAILED')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at timestamptz,
    PRIMARY KEY (payment_order_id, provider_payment_id, expected_status)
);
CREATE INDEX idx_event_time_holds_open ON payment_event_time_holds(created_at) WHERE resolved_at IS NULL;
GRANT SELECT, INSERT, UPDATE (resolved_at) ON payment_event_time_holds TO payment_runtime;
