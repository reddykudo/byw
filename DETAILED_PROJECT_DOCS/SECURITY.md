# Security and privacy — V1

Baseline for sandbox; production security review required. Source contracts: REQUIREMENTS, ARCHITECTURE, DATABASE, DECISIONS, API. No live keys or real customer funds until release gates pass.

## Trust boundaries
Nginx only public ingress; route explicit public API allowlist and static frontend. Deny /internal, private Actuator and database ports publicly. Three DB credentials with least privilege, separate migration/runtime roles, no cross-DB reads. Internal API key scoped by caller and endpoint; reject missing/invalid/duplicate/revoked401, wrong service403. Rotation preserves caller identity and rate bucket; compare secrets constant-time. Private network is not sufficient authentication. Internal TLS/mTLS and rotation policy pending production approval.

## Contributor authentication
Spring Security + Spring Session JDBC, no JWT/Redis. Email normalized trim/lowercase max254 bytes, keyed HMAC lookup, encrypted personal fields. Argon2id salt16 bytes/hash32, memory65536KiB, iterations3, parallelism1; benchmark resource exhaustion. Generic401 for invalid/blocked/deleted; five failures lock15m, locked requests do not extend lock. Fixed24h session, rotate ID and CSRF on login; cookie SESSION Secure HttpOnly SameSite=Lax host-only, Path=/, no token in JS storage. Masked BREACH CSRF token from /csrf, send specified header for login/logout/password/profile mutations. Forced password change403 for other protected routes. Password 15–128 Unicode characters, current password verification, common-password screening, revoke stale sessions. ACTIVE/INACTIVE may use unrestricted dashboard; blocked/deleted/revoked cannot. Operator-only recovery and onboarding, no signup or admin HTTP API. Operator identity verification procedure remains open.

## Authorization matrix
| Surface | Allowed |
|---|---|
| Public contributor/profile/catalogue/preview/order/status/retry | Anonymous, minimal DTOs, active public profile only |
| Payment verify | Anonymous but strict provider evidence; UUID alone never authorizes success |
| Razorpay webhook | Valid raw-body signature, separate secret |
| Contributor me/profile/history/dashboard | Own session UUID, CSRF on mutations |
| Order eligibility/Payment creation and retry | Scoped Order caller only |
| Order payment-events | Scoped Payment caller only |
| Order history/Payment financial summaries | Scoped Contributor caller only |
| Operator mutations | Controlled manual workflow, audited |

History owner derived from session, never request body. Order SQL scopes contributor and successful status, revalidate projection before decrypt. Generic404 missing/unowned/unsuccessful. Payment verifies exact owner and ID set; no partial enrichment. UUID-only public receipt access is accepted sandbox design, not authentication; minimize output, no PII, no internal ledger, reassess before live.

## Data protection
AES-256-GCM per field, random96-bit nonce, 128-bit tag, external versioned keys; AAD binds original entity UUID, field and format/version. Dedicated HMAC key for lookup and separate cursor HMAC-SHA256 key. Never reuse nonce/key pair, never store plaintext keys in DB or repository. Retain historical keys securely; rotation/backup/restore and erasure policy must be tested. No PII to Payment/provider metadata. Order consent-first SQL CASE masks ciphertext before retrieval; application rechecks consent and ownership before decrypt. No details row or false consent → all null, anonymous true. True consent reveals supplied fields only; WhatsApp consent independent, requires phone. Max3 decrypt/detail, max300/page, outside DB transaction; any required decrypt failure rejects whole response. Missing key/tag corruption500, transient key service503. No caching decrypted values; Java String erasure not guaranteed. Consent withdrawal, legal retention and deletion unresolved.

## Validation and browser protections
Strict Jackson unknown/duplicate/coercion rejection; canonical UUIDv4 case-insensitive, normalize lowercase, no trim; integer paise overflow-safe. Parameterized SQL, explicit DTOs, no entity serialization. Public username ASCII lowercase alphanumeric7–20. Name50/message250/biography100 codepoints, plain text; Indian phone +91[6-9][0-9]{9}. React escaped rendering, no dangerouslySetInnerHTML. HTTPS links allowlisted platform/domain; no server fetch of user URLs. Picture JPEG/PNG/WebP ≤5MiB, verify decoded content/dimensions, resource limits, reencode512x512 WebP, random UUID filename, no path traversal or executable uploads; coordinate orphan cleanup. No arbitrary CORS; same-origin preferred, explicit dev origin only, no wildcard credentials. no-store sensitive responses, nosniff, no-referrer for order pages, CSP allow only verified checkout origins (test before enforce), frame protection except required checkout behavior. No analytics on checkout/history URLs or PII.

## Limits and deadlines
| Route | Baseline |
|---|---|
| Catalogue | 120/min/IP |
| Preview | 60/min/IP, 1KiB |
| Create | 10/min/IP burst3, 4KiB, 30s overall |
| Status | 30/min/IP burst5, per order+trusted IP 30/min, 15s |
| Retry | 10/min/IP, per order5/min, 1KiB max but body forbidden, 30s |
| Contributor history | 120/min/IP, 60/min/session contributor, 15s |
| Internal | 300/min/caller, burst25, instance-local Bucket4j |
| Payment events | 4KiB, proposed15s |
| Verify | proposed10/min/IP, 5/min/order, 4KiB |
| Webhook | proposed256KiB, provider rate calibration pending |

Nginx replaces untrusted request IDs, forwards trusted client IP only from configured proxy; MDC propagated and cleared. Bounded limiter caches (order TTL10m max100000), no Redis. SQL statement timeout3s, lock2s for mutations; enforce actual PostgreSQL settings, not just annotation. Connect2s, internal read5s (create/retry15s), provider10s; safe retries max2 additional jitter200ms–2s within deadline. Never blindly retry ambiguous provider create. Exact header limits pending; test oversized and malformed requests.

## Secrets, audit and incidents
Environment/secret mount only: DB passwords, API keys, provider test secret, webhook secret, encryption/HMAC keys. No secrets in Vite env, git, logs, screenshots, Postman exports. Startup reject live keys with stub; production must reject stub entirely. Separate sandbox/live infrastructure. Audit operator and required state changes atomically with allowlisted fields; DB triggers use transaction-local actor/request/reason, direct SQL SESSION_USER. Audit immutable, restricted access. No raw body, signature, PII, credentials, financial payload or full sensitive URL in logs; metric labels bounded, no UUID. Alert on ownership/integrity conflicts, key missing, unexpected capture, outbox exhaustion. Incident: restrict access, preserve ledger/audit, rotate affected secrets, investigate and reconcile; never delete evidence. Backup encryption and restore access tested. Production retention, consent withdrawal, key rotation, internal TLS, legal/privacy review and incident contact ownership are blockers.


## Detailed specification supplement
Read RECOVERY_AND_COVERAGE.md, database/API_AMENDMENTS.md and the per-endpoint files under api/. Historical test budgets are not executed tests. Resolve documented conflicts before coding; do not invent missing historical approvals.
