-- Read-only triage for Payment V9+. Only nonzero counts are returned.
BEGIN READ ONLY;
SET LOCAL statement_timeout = '5s';
WITH findings(issue, affected) AS (
    SELECT 'AMBIGUOUS_CREATION', count(*) FROM payment_orders WHERE status='UNKNOWN'
    UNION ALL SELECT 'LEGACY_TIMING_HOLD', count(*) FROM payment_orders
        WHERE missing_event_time AND status <> 'PAID'
    UNION ALL SELECT 'UNVERIFIED_EVENT_TIME', count(*) FROM payment_event_time_holds WHERE resolved_at IS NULL
    UNION ALL SELECT 'WEBHOOK_FAILED', count(*) FROM webhook_events WHERE status='FAILED'
    UNION ALL SELECT 'OUTBOX_FAILED', count(*) FROM outbox_events WHERE status='FAILED'
    UNION ALL SELECT 'WEBHOOK_LEASE_EXPIRED', count(*) FROM webhook_events
        WHERE status='PROCESSING' AND locked_until <= now()
    UNION ALL SELECT 'OUTBOX_LEASE_EXPIRED', count(*) FROM outbox_events
        WHERE status='PROCESSING' AND locked_until <= now()
    UNION ALL SELECT 'UNEXPECTED_CAPTURE_HISTORY', count(*) FROM financial_transactions
        WHERE transaction_type='UNEXPECTED_CAPTURE'
)
SELECT issue, affected FROM findings WHERE affected > 0 ORDER BY issue;
COMMIT;
