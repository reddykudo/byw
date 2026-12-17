# State and financial acceptance

# Payment Service API — delegated design baseline
Previously agreed inter-service contracts retained; new public verification/webhook and detailed aggregate semantics proposed. Provider verification pending. Payment owns provider evidence, accepted capture, ledger and outbox; never owns Order state or contributor PII.

| Method/path | Caller | Success |
|---|---|---|
| POST /internal/v1/payments/fee-estimate | Order | 200 PAYMENT_FEE_ESTIMATED |
| POST /internal/v1/payments/orders | Order | 201 PAYMENT_ORDER_CREATED / 202 PAYMENT_ORDER_PROCESSING (proposed) |
| GET /internal/v1/payments/orders/by-order/{orderId} | Order | 200 PAYMENT_ORDER_FETCHED |
| POST /internal/v1/payments/orders/by-order/{orderId}/retry | Order | 200 PAYMENT_RETRY_AUTHORIZED / PAYMENT_ALREADY_SUCCESSFUL; 202 PAYMENT_RETRY_PROCESSING |
| GET /internal/v1/payments/retry-operations/{retryOperationId} | Order | 200 PAYMENT_RETRY_OPERATION_FETCHED |
| POST /api/v1/payments/verify | public | 200 PAYMENT_VERIFIED / 202 PAYMENT_VERIFICATION_PENDING (proposed) |
| POST /api/v1/webhooks/razorpay | provider | 200 after durable receipt |
| POST /internal/v1/contributors/{contributorId}/transactions/financial-summary | Contributor | 200 TRANSACTION_FINANCIAL_SUMMARY_FETCHED |
| GET /internal/v1/contributors/{contributorId}/financial-summary | Contributor | 200 FINANCIAL_SUMMARY_FETCHED (proposed route) |


## State and financial acceptance
Payment aggregate INITIATED->CREATING->CREATED/UNKNOWN/FAILED; UNKNOWN->CREATED/CREATING/FAILED only authoritative resolution; FAILED->INITIATED only definitive noncreation; CREATED->PAID terminal. Attempt PENDING->AUTHORIZED/CAPTURED/FAILED; AUTHORIZED->CAPTURED/FAILED; FAILED->AUTHORIZED/CAPTURED verified late; CAPTURED terminal. Only actual verified provider payment ID creates attempt. Under aggregate lock, record every verified capture; accept only matching order/amount/INR and one accepted per aggregate (partial unique). Atomic accepted attempt + parent PAID + revision + immutable financial transaction/entries + payment event + outbox. Unexpected extra/mismatch capture record UNEXPECTED_CAPTURE, no duplicate entitlement/commission, critical manual resolution. Refund/chargeback/correction append signed ledger, no historical order regression. Actual fee/tax unknown not zero; adjustments separate. Revision increments on externally relevant aggregate changes, not read/delivery/no-op; original revision frozen in event. Failure outbox flags reflect aggregate at revision, not just attempt; never fabricate payment ID. Event timestamp source must be verified; no invented provider capture time. Outbox OAPI09 contract in ORDER_API.md.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

Provider-dependent claims and newly drafted contracts require sandbox verification; not previously approved in full.
