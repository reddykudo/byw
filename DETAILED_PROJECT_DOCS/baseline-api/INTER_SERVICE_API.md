# Inter-service contracts and implementation gates
Read API.md, CONTRIBUTOR_API.md, ORDER_API.md, PAYMENT_API.md, RAZORPAY_API.md. No cross-database queries. Three independent Maven services, one PostgreSQL instance with separate DBs/users, Flyway, Hibernate validate, Docker Compose private network, Nginx public HTTPS. No broker V1.

| Caller -> owner | Contract |
|---|---|
| Order -> Contributor | GET eligibility by username OR contributorId (deferred; deterministic sandbox stub) |
| Order -> Payment | POST fee-estimate; POST orders; GET orders/by-order/{orderId}; POST retry; GET retry-operations/{id} |
| Payment -> Order | POST payment-events, durable outbox |
| Contributor -> Order | GET transaction list/detail |
| Contributor -> Payment | POST transaction financial-summary; GET dashboard financial-summary |
| Payment -> Razorpay | Adapter only |

All internal calls scoped X-Internal-API-Key and X-Request-ID. No PII sent to Payment. Order history returns only consented details to Contributor. No network inside local DB transactions. Caller validates response envelope, code, IDs, exact monetary snapshots, currency and revision; malformed502. Deadline budgets include retries and enrichment. Outbox at least once, idempotent committed effects; same immutable event ID/payload, no distributed transaction. Order creation committed before Payment mutation. Payment acceptance and ledger/outbox committed before Order success. Order receipt after local event commit. Reconcile unresolved beyond expiry; never reopen success. Financial reversal is separate ledger adjustment.

## Required schema amendments to DATABASE.md
These are design amendments, not executed migrations. Original DATABASE.md remains unchanged.
```sql
-- Order DB
ALTER TABLE orders ADD COLUMN last_applied_payment_revision BIGINT NOT NULL DEFAULT 0 CHECK (last_applied_payment_revision >= 0);
ALTER TABLE orders ADD COLUMN payment_order_id UUID UNIQUE;
ALTER TABLE processed_events ADD COLUMN event_version INTEGER NOT NULL CHECK (event_version > 0);
ALTER TABLE processed_events ADD COLUMN payload_hash BYTEA NOT NULL CHECK (octet_length(payload_hash)=32);
-- Payment DB
ALTER TABLE payment_orders ADD COLUMN payment_revision BIGINT NOT NULL DEFAULT 0 CHECK (payment_revision >= 0);
ALTER TABLE payment_orders ADD COLUMN appreciation_amount_in_paise BIGINT NOT NULL CHECK (appreciation_amount_in_paise > 0 AND appreciation_amount_in_paise % 100 = 0);
ALTER TABLE payment_orders ADD COLUMN commission_amount_in_paise BIGINT NOT NULL CHECK (commission_amount_in_paise >= 0);
ALTER TABLE payment_orders ADD COLUMN contributor_entitlement_in_paise BIGINT NOT NULL CHECK (contributor_entitlement_in_paise > 0);
ALTER TABLE payment_orders ADD COLUMN estimated_gateway_fee_in_paise BIGINT NOT NULL CHECK (estimated_gateway_fee_in_paise >= 0);
ALTER TABLE payment_orders ADD COLUMN estimated_gateway_tax_in_paise BIGINT NOT NULL CHECK (estimated_gateway_tax_in_paise >= 0);
ALTER TABLE payment_orders ADD COLUMN expires_at TIMESTAMPTZ NOT NULL;
ALTER TABLE payment_orders ADD CHECK (appreciation_amount_in_paise::numeric = commission_amount_in_paise::numeric + contributor_entitlement_in_paise);
ALTER TABLE payment_orders ADD CHECK (amount_in_paise::numeric = appreciation_amount_in_paise::numeric + estimated_gateway_fee_in_paise + estimated_gateway_tax_in_paise);
CREATE UNIQUE INDEX uq_payment_retry_processing ON idempotency_keys(payment_order_id) WHERE operation='RETRY_PAYMENT' AND status='PROCESSING' AND payment_order_id IS NOT NULL;
```
Update P08 operation CHECK to CREATE_PAYMENT_ORDER/RETRY_PAYMENT; inspect actual constraint name before migration. Immutable payment_order_id null->assigned once, financial snapshots/expiry immutable, revision monotonic. Integrate into initial migrations if empty; populated DB needs explicit backfill, never fabricate values. C06 deferred do not migrate. Verify existing history partial index and unique constraints. No new tables. Existing audit allowlists must include approved association/state fields without PII.

## Codex implementation sequence
1. Read source requirements/architecture/database/decisions and API bundle; reconcile documented amendments, generate AGENTS.md and task checklist.
2. Common envelope, strict validation, security, correlation, config, migrations, Testcontainers.
3. Contributor auth/profile/public; sandbox eligibility stub isolated.
4. Order catalogue/preview and Payment fee estimate.
5. Payment aggregate/create adapter and Order creation with idempotency.
6. Verification/webhook/ledger/outbox and OAPI09 atomic processing.
7. Status/retry/recovery/expiry, frontend checkout.
8. History/dashboard financial summaries and consent enforcement.
9. WhatsApp worker, observability, end-to-end tests, OpenAPI/Postman generated from actual contracts.
10. Resolve production gates before live deployment.

## Release gates
JUnit5 Mockito MockMvc Spring Security Test PostgreSQL Testcontainers WireMock jqwik Maven Surefire/Failsafe; Vitest Playwright; deterministic Clock and concurrency barriers/fault injection. Verify all response codes, strict schemas, real indexes and lock timeouts, zero cross-owner disclosure, all consent combinations, no PII logging, no network in transaction, same-key recovery, duplicate/out-of-order/late events, one accepted capture, no duplicate ledger/notification, actual provider behaviour, benchmark and deadline enforcement. No test counts are executed results. Proposed contracts and route names must be reviewed against implementation; no machine-readable OpenAPI generated yet.

## Outstanding decisions
C06/CAPI19 account verification, legal business/payment flow and RBI/provider approval, Razorpay Route/split/instant settlement and failed payout recovery, mandatory refund/chargeback operations, GST/TDS/invoice policy, actual fee variance allocation, consent withdrawal/retention/erasure, historical key and credential rotation, internal TLS/mTLS, precise header limits, alert collection/retention/delivery, provider timestamp semantics and clock skew, exact provider retry/discovery guarantees. No live payments until resolved.
