# Approved API amendments to preserved DATABASE.md
Do not edit original specification silently. Apply these to initial Flyway migrations after checking actual column names.
- O03 orders: last_applied_payment_revision BIGINT NOT NULL DEFAULT 0 CHECK >=0; payment_order_id nullable UUID UNIQUE, assign once, no cross-DB FK.
- P01 payment_orders: payment_revision BIGINT NOT NULL DEFAULT 0 CHECK >=0; appreciation_amount_in_paise, commission_amount_in_paise, contributor_entitlement_in_paise, estimated_gateway_fee_in_paise, estimated_gateway_tax_in_paise BIGINT, expires_at TIMESTAMPTZ. Existing amount_in_paise is total. Validate A=C+E and T=A+F+G.
- P08 idempotency_keys: add RETRY_PAYMENT to operation check; partial unique index uq_payment_retry_processing on payment_order_id WHERE operation='RETRY_PAYMENT' AND status='PROCESSING' AND payment_order_id IS NOT NULL.
- O07 processed_events: event_version INTEGER NOT NULL CHECK >0; payload_hash BYTEA NOT NULL CHECK octet_length=32. Permanent immutable.
- O03 successful history index (contributor_id,completed_at DESC,id DESC) WHERE status='SUCCESSFUL'; verify existing index before adding.
- OAPI03/04/05 must validate payment aggregate association; status GET remains read-only. OAPI07/08 unaffected except shared logging changes.
- C06 remains deferred. No settlement tables or live payment enablement.
