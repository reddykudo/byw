# Create payment aggregate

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


## Create payment aggregate
Idempotency-Key = Order UUID, permanent CREATE_PAYMENT_ORDER. Request:
```json
{"orderId":"550e8400-e29b-41d4-a716-446655440002","contributorId":"550e8400-e29b-41d4-a716-446655440003","pricing":{"appreciationAmountInPaise":10000,"commissionAmountInPaise":1000,"contributorEntitlementInPaise":9000,"estimatedGatewayFeeInPaise":205,"estimatedGatewayTaxInPaise":37,"totalPayableInPaise":10242,"currency":"INR"},"expiresAt":"2026-12-15T06:30:00Z"}
```
201 data {paymentOrderId,orderId,status:"CREATED",checkout:{provider:"RAZORPAY",keyId,providerOrderId,amountInPaise,currency},paymentRevision} (revision field proposed required to align OAPI04). 202 durable processing same IDs/status/revision checkout:null. Validate exact snapshots, expiry and identity; unique order_id, provider ID unique; reserve key and aggregate before provider call. Claim INITIATED->CREATING with version fence, commit, call provider, finalize under lock. UNKNOWN on ambiguous response; no blind retry. Definitive noncreation only permits retry. Duplicate409 with safe association; caller GET recovery, no replay. 30s overall Order budget, internal response15s, provider10s. 400/401/403/409/429/500/502 INVALID_PROVIDER_RESPONSE/503/504. No network in tx.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

Provider-dependent claims and newly drafted contracts require sandbox verification; not previously approved in full.
