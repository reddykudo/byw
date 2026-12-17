# OAPI02 — PRICE PREVIEW

## OAPI02 price preview
Request {appreciationItemId:UUID}; response {appreciationItemId,name,icon,priceInPaise,estimatedGatewayFeeInPaise,estimatedGatewayTaxInPaise,totalPayableInPaise,currency}. Latest active item, whole rupee price. Payment fee estimate internal POST; no commission calculation, writes, locks, preview token or idempotency. One SELECT; 10s overall; Nginx60/min/IP; 1KiB body. 400/404/405/413/415/429/500/502/503/504.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

## Fee calculation and execution
Order reads item once in short read-only transaction; closes it before POST /internal/v1/payments/fee-estimate. Body {appreciationAmountInPaise,currency}. Payment returns amount, estimatedGatewayFeeInPaise, estimatedGatewayTaxInPaise,totalPayableInPaise,currency. F=HALF_UP(T*f/10000), G=HALF_UP(F*g/10000), T=A+F+G; smallest valid integer fixed point, overflow safe, bounded algorithm. Example 10000+205+37=10242. No actual provider quote or commission. Verify response association/arithmetic, fail502 malformed, 503 unavailable,504 deadline. Connect2s response5s max2 safe retries jitter200ms–2s within10s. No preview token, no DB write. Reconfirm every component at creation even if price decreases. Tests: invalid UUID, missing item, inactive/deleted, overflow, rounding boundaries, zero rates, malformed upstream, wrong currency/amount, timeout, no network in transaction, no provider call, no cache.

Historical planned scenario budget: 156. Expanded test cases are proposed, not a claim of exact historical enumeration.
