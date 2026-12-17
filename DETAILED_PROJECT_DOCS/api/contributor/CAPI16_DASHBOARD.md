# CAPI16 — DASHBOARD

GET /api/v1/contributors/me/dashboard; unrestricted session. Lifetime/currentMonth IST boundaries; count and signed gross/commission/net INR from Payment financial-summary periodStart/periodEnd. 10s deadline; no settlement claim.

## Dashboard and history
Session identity only; ACTIVE/INACTIVE nondeleted with unrestricted session; blocked/deleted/revoked401, forced password change403. Dashboard lifetime and currentMonth IST boundaries, counts and signed gross/commission/net INR; Payment financial-summary owns ledger values. Deadline10s. No settlement claim from entitlement.
Transaction DTO:
```json
{"orderId":"550e8400-e29b-41d4-a716-446655440002","appreciation":{"name":"Coffee","amountInPaise":10000},"financials":{"grossAppreciationInPaise":10000,"platformCommissionInPaise":1000,"netEarningsInPaise":9000,"currency":"INR"},"appreciator":{"name":null,"phone":null,"message":null,"anonymous":true},"paymentStatus":"SUCCESSFUL","createdAt":"2026-12-15T06:00:00Z","completedAt":"2026-12-15T06:02:00Z"}
```
List data {transactions:[DTO],pagination:{limit,hasMore,nextCursor}}. Limit1–100 default20; signed cursor owned by Order. Detail generic404 missing/unowned/unsuccessful. Sequential Order GET then Payment POST financial-summary with exact order IDs; skip Payment on empty or failure. Validate exact ID set, ownership, currency and signed arithmetic, preserve ordering; no partial or zero substitution. Three logical SELECTs nonempty, two empty across services; no cross-DB access. 15s overall, Nginx120/min/IP, Contributor60/min/session contributor, internal300/min/caller. Internal invalid request/auth/500/malformed ->502, 404 detail ->404, invalid cursor ->400, exhausted429/503 ->503, 504 ->504; internal auth failure never logs out browser. Frontend memory only, manual load more/retry, clear on logout/account switch, no polling.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

## Test design
- IST month boundary: assert response, side effects and privacy invariants.
- empty: assert response, side effects and privacy invariants.
- signed adjustments: assert response, side effects and privacy invariants.
- exact ownership: assert response, side effects and privacy invariants.
- timeout: assert response, side effects and privacy invariants.
- malformed totals: assert response, side effects and privacy invariants.
- no partial: assert response, side effects and privacy invariants.
- blocked session: assert response, side effects and privacy invariants.

Historical scenario budget: 153. Exact historical individual tests not recovered. Routes and DTO shapes not explicitly preserved are proposed; see baseline API and original specifications.
