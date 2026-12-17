-- Only one retry can remain unresolved for an order, even across service instances.
CREATE UNIQUE INDEX uq_processing_order_retry ON idempotency_keys(order_id)
    WHERE operation = 'RETRY_PAYMENT' AND status = 'PROCESSING' AND order_id IS NOT NULL;
CREATE INDEX idx_order_recovery ON idempotency_keys(id, updated_at) WHERE status = 'PROCESSING';
CREATE INDEX idx_order_open_deadlines ON orders(id, expires_at) WHERE status IN ('CREATED', 'PAYMENT_PENDING');
