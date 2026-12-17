# CAPI06 — CSRF

GET /api/v1/contributors/csrf; masked BREACH token, data {token,headerName}; public bootstrap, refresh after login rotation. No cache.

## Authentication
Login JSON {email,password}; normalize email trim/lowercase max254 bytes, HMAC lookup, Argon2id verification. Generic401 for bad credentials/blocked/deleted, five failures lock15m, no lock extension by locked requests; inactive may login. Rotate session and CSRF on login; fixed24h, no sliding extension. Logout idempotent200 with CSRF. Session returns authenticated false for absent/expired/revoked; DB unavailable503. Forced password change restricts other authenticated operations (403). Password JSON {currentPassword,newPassword}; verify current, new15–128 Unicode characters, common password screening, Argon2id salt16/hash32/memory65536KiB/iterations3/parallelism1; invalidate stale sessions. Recovery operator only, identity verification deferred. CSRF masked BREACH token; frontend refresh after session rotation.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

## Test design
- token masking: assert response, side effects and privacy invariants.
- missing session: assert response, side effects and privacy invariants.
- cookie: assert response, side effects and privacy invariants.
- rotation: assert response, side effects and privacy invariants.
- invalid token: assert response, side effects and privacy invariants.
- cross-origin: assert response, side effects and privacy invariants.
- no logging: assert response, side effects and privacy invariants.

Historical scenario budget: 52. Exact historical individual tests not recovered. Routes and DTO shapes not explicitly preserved are proposed; see baseline API and original specifications.
