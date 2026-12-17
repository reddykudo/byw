# Razorpay outbound API — sandbox integration proposal
Provider-specific adapter only; no Razorpay DTOs outside Payment Service. Base https://api.razorpay.com/v1, Basic Auth key ID/key secret, HTTPS, external test credentials. These are known integration patterns, not freshly verified documentation or tested guarantees. Check official https://razorpay.com/docs/api/ before implementation.

| Adapter operation | HTTP |
|---|---|
| createOrder | POST /orders |
| fetchOrder | GET /orders/{providerOrderId} |
| fetchPayment | GET /payments/{providerPaymentId} |
| listOrderPayments (proposed reconciliation) | GET /orders/{providerOrderId}/payments |

Create request {amount:10242,currency:"INR",receipt:"550e8400-e29b-41d4-a716-446655440002",partial_payment:false}; receipt internal order UUID, no PII. Validate response id/entity/amount/currency/receipt/status; tolerate unknown fields, reject missing required or mismatches. Receipt correlation is not guaranteed idempotency. Do not assume lookup by receipt is complete or reliable. Persist local aggregate before outbound call; unknown response -> UNKNOWN, reconcile, never blindly create again. Fetch response payment id/order_id/amount/currency/status/captured and relevant verified timestamps; require matching stored order and captured status, not authorization alone. Actual fee/tax optional verified evidence; unknown remains unknown. Capture mode and exact capture timestamp availability require provider verification; no automatic manual capture endpoint in this baseline.

Checkout receives public keyId, providerOrderId, amount, currency. Browser returns razorpay_order_id, razorpay_payment_id, razorpay_signature; map to internal verify DTO. HMAC-SHA256 over stored provider order ID + literal `|` + payment ID with API secret, constant-time comparison of decoded signature. Signature alone does not establish captured amount or acceptance. Webhook HMAC-SHA256 over exact raw body using separate webhook secret; verify before parsing. Key rotation must retain appropriate historical webhook secret during delivery overlap; operational policy pending. No secrets in browser/logs. Webhook endpoint public HTTPS tunnel for sandbox only; verify event IDs and retries against provider docs.

Connect2s/read10s; safe GET max2 additional retries jitter200ms–2s within caller deadline; POST create no blind retry on timeout/5xx/ambiguous response. Normalize provider errors to definitive noncreation only with documented evidence, transient/unknown otherwise. No raw provider error to public client. Provider adapter interface createOrder/fetchOrder/fetchPayment/listOrderPayments; normalized records, separate Razorpay client DTOs, external config. No direct provider calls from Order/Contributor.

Sandbox checklist: test keys, create order, successful test payment, failed payment, checkout signature, raw webhook signature, duplicate webhook, provider order reuse, interrupted create response, amount/currency mismatch, expiry/late capture, repeated checkout/extra capture, fee/tax evidence, provider order discovery. Manual test payment previously succeeded; this does not establish backend implementation or provider guarantees. Use simulations for cases sandbox cannot reproduce. Live Route/split/instant settlement, KYC, personal bank eligibility, refunds and tax unresolved; do not enable live credentials.
