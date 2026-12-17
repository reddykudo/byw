# Aggregate status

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


## Aggregate status
GET body/queryless. Proposed complete data:
```json
{"orderId":"550e8400-e29b-41d4-a716-446655440002","paymentOrderId":"550e8400-e29b-41d4-a716-446655440004","contributorId":"550e8400-e29b-41d4-a716-446655440003","paymentStatus":"CHECKOUT_READY","paymentRevision":2,"retryAllowed":false,"checkout":{"provider":"RAZORPAY","keyId":"rzp_test_example","providerOrderId":"order_example","amountInPaise":10242,"currency":"INR"},"acceptedPayment":null,"pricing":{"appreciationAmountInPaise":10000,"commissionAmountInPaise":1000,"contributorEntitlementInPaise":9000,"estimatedGatewayFeeInPaise":205,"estimatedGatewayTaxInPaise":37,"totalPayableInPaise":10242,"currency":"INR"},"expiresAt":"2026-12-15T06:30:00Z"}
```
acceptedPayment when present {paymentId,paymentStatus:"CAPTURED",accepted:true,amountInPaise,currency,capturedAt}. One consistent DB snapshot, no provider call or mutation. Status NOT_STARTED/PROCESSING/CHECKOUT_READY/PAYMENT_IN_PROGRESS/FAILED/SUCCESSFUL/UNKNOWN derived from aggregate and attempts; never infer retry from missing row. 404 PAYMENT_ORDER_NOT_FOUND. Checkout only safe unexpired; retryAllowed advisory definitive no unresolved/accepted and safe provider state. 5s deadline. Exact snapshot/association supports OAPI09 recovery.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

Provider-dependent claims and newly drafted contracts require sandbox verification; not previously approved in full.
