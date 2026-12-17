# CAPI03 — LOGIN

POST /api/v1/contributors/login; CSRF required. JSON email,password. Normalize email trim/lowercase; HMAC lookup, Argon2id verify; generic401 invalid credentials/blocked/deleted. ACTIVE/INACTIVE allowed. Five failures lock15m; locked requests do not extend. Short pessimistic lock for counters and revalidation; rotate session and CSRF, fixed24h. Forced change restricted session. Selective audit no password/hash.

## Authentication
Login JSON {email,password}; normalize email trim/lowercase max254 bytes, HMAC lookup, Argon2id verification. Generic401 for bad credentials/blocked/deleted, five failures lock15m, no lock extension by locked requests; inactive may login. Rotate session and CSRF on login; fixed24h, no sliding extension. Logout idempotent200 with CSRF. Session returns authenticated false for absent/expired/revoked; DB unavailable503. Forced password change restricts other authenticated operations (403). Password JSON {currentPassword,newPassword}; verify current, new15–128 Unicode characters, common password screening, Argon2id salt16/hash32/memory65536KiB/iterations3/parallelism1; invalidate stale sessions. Recovery operator only, identity verification deferred. CSRF masked BREACH token; frontend refresh after session rotation.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

## Test design
- wrong password: assert response, side effects and privacy invariants.
- nonexistent email: assert response, side effects and privacy invariants.
- blocked: assert response, side effects and privacy invariants.
- inactive: assert response, side effects and privacy invariants.
- fifth failure: assert response, side effects and privacy invariants.
- lock expiry: assert response, side effects and privacy invariants.
- concurrent failures: assert response, side effects and privacy invariants.
- session fixation: assert response, side effects and privacy invariants.
- CSRF: assert response, side effects and privacy invariants.
- DB outage: assert response, side effects and privacy invariants.

Historical scenario budget: 54. Exact historical individual tests not recovered. Routes and DTO shapes not explicitly preserved are proposed; see baseline API and original specifications.
