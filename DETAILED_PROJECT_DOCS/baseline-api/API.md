# Appreciation Platform — API specification V1
Status: design baseline, 2026-12-15. Java Spring Boot / Maven, PostgreSQL, React TypeScript, Nginx. No implementation or tests executed. Later API decisions supersede indicative routes in ARCHITECTURE.md. Read REQUIREMENTS.md, DATABASE.md and DECISIONS.md alongside this bundle. Previously confirmed decisions are retained; remaining OAPI09 and Payment/provider contracts are delegated design proposals, not verified provider capabilities.

## Files
- CONTRIBUTOR_API.md — contributor public/session/internal contracts
- ORDER_API.md — catalogue, pricing, orders, retry, history, payment events
- PAYMENT_API.md — payment aggregate, verification, webhook, ledger summaries
- RAZORPAY_API.md — outbound adapter and sandbox checks
- INTER_SERVICE_API.md — coordination, migration amendments, acceptance gates

## Common protocol (API01)
Public `/api/v1`, private `/internal/v1`; no service prefix. JSON camelCase, canonical UUIDv4 (uppercase accepted then normalized, no trimming), integer signed 64-bit paise, INR, UTC ISO-8601 timestamps. Strict JSON unknown/duplicate properties and coercion rejection; provider adapter tolerates additional fields but validates required fields. All application responses contain success, code, message, data, errors, requestId, timestamp; optional metadata. Errors have data:null and errors array of {field,code,message}; success errors:[]. Example:
```json
{"success":true,"code":"ORDER_FETCHED","message":"Order fetched.","data":{},"errors":[],"requestId":"req-example","timestamp":"2026-12-15T07:00:00Z"}
```
HTTP 200/201/202 success, 400 invalid, 401 unauthenticated, 403 forbidden, 404 absent, 405 method, 409 conflict, 413 size, 415 media type, 429 rate, 500 internal, 502 invalid upstream, 503 unavailable, 504 deadline. Timeout is not proof of payment failure. Standard codes UPPER_SNAKE_CASE; no stack traces or raw provider errors. 405 Allow; 429 Retry-After actual ceil seconds and metadata.retryAfterSeconds. Cache-Control:no-store, X-Content-Type-Options:nosniff, X-Request-ID; gateway replaces untrusted correlation ID, internal calls propagate it. Infrastructure and provider webhook responses may differ.

Public contributor session: Spring Session JDBC, SESSION Secure HttpOnly SameSite=Lax host-only fixed 24h; CSRF for authenticated mutations and login/logout. Public appreciator endpoints no login/CSRF. Internal X-Internal-API-Key scoped service identity and endpoint permission, no browser session, private ports. HTTPS public; internal TLS/mTLS production gate. No raw URLs, credentials, PII, bodies or ciphertext in logs. Bounded metric labels. Nginx IP limits and Bucket4j per instance; no Redis. Internal default 300/min/caller burst25 greedy5/s, shared across transaction list/detail; rotation same bucket. SQL statement timeout 3s, lock timeout 2s where applicable, no network inside DB transactions. Internal connect2s/read5s, provider read10s; max2 additional attempts with jitter 200ms–2s only safe reads or same-key recovery within total deadline. No blind provider creation retry. Dev/test Swagger/OpenAPI and Postman; disabled public production docs.

## Status and exclusions
Contributor eligibility/account verification deferred; sandbox deterministic stub only, reject stub with live credentials or production. Settlement, Route approval, bank verification, tax, mandatory refunds and chargeback operations, privacy retention/withdrawal, key rotation, internal transport encryption and compliance approval are production gates. No voluntary refunds, no settlement API invented. All tests planned, not run. Payment and Razorpay contracts below require sandbox/provider verification; not an OpenAPI-generated implementation.
