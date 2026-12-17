# CAPI01 — PUBLIC_PROFILE

Public GET /api/v1/public/contributors/{username}; active nondeleted only. Two read-only DTO projection SELECTs: contributor/profile/category then active social links. Strict username ^[a-z0-9]{7,20}$. Generic404 for missing/inactive/blocked/deleted. Public data username,fullName,profilePictureUrl,biography,category,socialLinks; no UUID, contact or finance. No cache or catalogue call.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

## Test design
- username boundaries: assert response, side effects and privacy invariants.
- invalid Unicode: assert response, side effects and privacy invariants.
- inactive/blocked/deleted: assert response, side effects and privacy invariants.
- missing profile: assert response, side effects and privacy invariants.
- link ordering: assert response, side effects and privacy invariants.
- no PII: assert response, side effects and privacy invariants.
- two SELECTs: assert response, side effects and privacy invariants.

Historical scenario budget: 28. Exact historical individual tests not recovered. Routes and DTO shapes not explicitly preserved are proposed; see baseline API and original specifications.
