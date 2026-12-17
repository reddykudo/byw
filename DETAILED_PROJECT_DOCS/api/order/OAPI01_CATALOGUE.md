# OAPI01 — CATALOGUE

## OAPI01 catalogue
Data {items:[{id,name,icon,priceInPaise}],currency:"INR"}. Active nondeleted only, price ASC,name ASC,id ASC; max20 active. Empty list200. No body/query, pagination, cache or downstream. One read-only SELECT READ COMMITTED. 400/405/429/500/503; Nginx120/min/IP.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

## Detailed execution
1. Reject body/query before repository invocation; no session, CSRF, idempotency or interservice call.
2. Read active nondeleted catalogue projection in one READ COMMITTED read-only transaction. Sort price ASC, name ASC, UUID ASC. Enforce global maximum 20 active items at administration boundary; do not silently truncate corrupt data.
3. Validate positive whole-rupee price, UUID, name and icon; return empty items array if none. No audit, writes, locks, cache or retry.
```sql
SELECT id,name,icon,price_in_paise FROM appreciation_items WHERE is_active = TRUE AND deleted_at IS NULL ORDER BY price_in_paise,name,id;
```
SQL column names must be reconciled with preserved DATABASE.md before migration; illustrative query. Response 200 APPRECIATION_ITEMS_FETCHED; 400 INVALID_REQUEST,405 METHOD_NOT_ALLOWED,429 RATE_LIMIT_EXCEEDED,500 INTERNAL_SERVER_ERROR,503 SERVICE_UNAVAILABLE. Nginx120/min/IP. Proposed components CatalogueController, CatalogueService, AppreciationItemRepository, CatalogueResponse. Tests: empty, one, twenty, ordering ties, inactive/deleted exclusion, corrupt price, invalid query/body, method, DB timeout, rate, no writes, one SELECT, no PII.

Historical planned scenario budget: 90. Expanded test cases are proposed, not a claim of exact historical enumeration.
