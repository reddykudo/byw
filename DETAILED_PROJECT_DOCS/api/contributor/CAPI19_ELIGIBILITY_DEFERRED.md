# CAPI19 — ELIGIBILITY_DEFERRED

GET /internal/v1/contributors/eligibility?username=... OR ?contributorId=...; mutually exclusive. Order only. Only lookup design confirmed; account verification deferred. Provisional data contributorId,username,fullName,eligible. Sandbox deterministic stub only; production fail closed.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

## Test design
- sandbox-only guard: assert response, side effects and privacy invariants.
- both/neither query: assert response, side effects and privacy invariants.
- wrong caller: assert response, side effects and privacy invariants.
- blocked contributor; final contract deferred: assert response, side effects and privacy invariants.

Historical scenario budget: deferred. Exact historical individual tests not recovered. Routes and DTO shapes not explicitly preserved are proposed; see baseline API and original specifications.
