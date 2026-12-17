# Retry authorization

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


## Retry authorization
POST by-order/{orderId}/retry; internal Idempotency-Key = persisted Order retry reservation UUID. Request {contributorId,pricing:<same seven fields>,lastAppliedPaymentRevision,expiresAt}. Under aggregate lock validate snapshots, expiry, revision, no accepted/unresolved, no active checkout or processing retry. P08 partial unique processing retry per aggregate. Reuse existing provider order if supported; only definitive noncreation permits new provider create. 200 data {paymentOrderId,orderId,paymentStatus:"CHECKOUT_READY",paymentRevision,checkout}; PAYMENT_ALREADY_SUCCESSFUL returns authoritative accepted evidence, checkout:null; 202 processing same association, checkout:null. 409 duplicate/retry not allowed/checkout already available/retry in progress/payment order expired/payment snapshot mismatch; 404 missing aggregate; common errors. Exact operation GET data {retryOperationId,orderId,paymentOrderId,operationStatus:PROCESSING|COMPLETED|FAILED}; 404 missing not proof. No automatic new key. Durable recovery, same version fencing as creation. Provider reuse/duplicate capture behaviour sandbox gate.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

Provider-dependent claims and newly drafted contracts require sandbox verification; not previously approved in full.
