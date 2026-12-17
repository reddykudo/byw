# Contributor Service API
Use common API.md envelope/security. Operator onboarding and bank changes are manual; no registration or operator HTTP APIs. Paths below use `/api/v1/contributors` unless explicitly stated. Routes not fully preserved in prior design context (login/session/password/CSRF/profile/public) are proposed consistent names; verify against repository before implementation.

| ID | Method/path | Auth | Success data / code |
|---|---|---|---|
| CAPI01 | GET /api/v1/public/contributors/{username} | public | public profile / CONTRIBUTOR_FETCHED |
| CAPI03 | POST /login | CSRF | session / LOGIN_SUCCESSFUL |
| CAPI04 | POST /logout | CSRF | null / LOGOUT_SUCCESSFUL |
| CAPI05 | GET /session | optional session | {authenticated:boolean} / SESSION_FETCHED |
| CAPI06 | GET /csrf | public | {token,headerName} / CSRF_TOKEN_FETCHED |
| CAPI07 | PUT /me/password | session+CSRF | null / PASSWORD_CHANGED |
| CAPI08 | GET /me | unrestricted session | full own profile / PROFILE_FETCHED |
| CAPI09 | PATCH /me/profile | unrestricted session+CSRF | updated profile / PROFILE_UPDATED |
| CAPI16 | GET /me/dashboard | unrestricted session | lifetime/currentMonth totals / DASHBOARD_FETCHED |
| CAPI17 | GET /me/transactions?limit=20&cursor=... | unrestricted session | transactions,pagination / TRANSACTIONS_FETCHED |
| CAPI18 | GET /me/transactions/{orderId} | unrestricted session | single transaction / TRANSACTION_FETCHED |
| CAPI19 | GET /internal/v1/contributors/eligibility?username=... OR ?contributorId=... | Order only | DEFERRED |

CAPI02 removed; CAPI10/11/13/14/15 merged into CAPI09; CAPI12 merged into CAPI08. 11 finalized, one deferred. GETs bodyless; reject unknown query parameters. Public username lowercase ASCII alphanumeric 7–20; active nondeleted only, generic404 otherwise. Public DTO {username,fullName,profilePictureUrl,biography,category,socialLinks}; fullName exposure is the later API decision overriding older database note; no email, phone, UUID or finance. Category {code,name}; links {platform,url,displayName}. Exact public username inclusion and category shape are proposed serialization details.

## Authentication
Login JSON {email,password}; normalize email trim/lowercase max254 bytes, HMAC lookup, Argon2id verification. Generic401 for bad credentials/blocked/deleted, five failures lock15m, no lock extension by locked requests; inactive may login. Rotate session and CSRF on login; fixed24h, no sliding extension. Logout idempotent200 with CSRF. Session returns authenticated false for absent/expired/revoked; DB unavailable503. Forced password change restricts other authenticated operations (403). Password JSON {currentPassword,newPassword}; verify current, new15–128 Unicode characters, common password screening, Argon2id salt16/hash32/memory65536KiB/iterations3/parallelism1; invalidate stale sessions. Recovery operator only, identity verification deferred. CSRF masked BREACH token; frontend refresh after session rotation.

## Profile
GET own profile includes own identity/contact, category, biography, picture, social links, status; never hashes or bank details. PATCH multipart/form-data parts `profile` JSON and `picture` binary, at least one. Proposed profile JSON {biography,secondaryPhone,socialLinks:[{platform,url,displayName}]} with omitted fields unchanged, explicit null clears optional scalar; socialLinks replacement semantics proposed, soft-delete replaced rows. Only editable fields allowed; name/username/email/primary phone/category/status operator-only. Biography max100 codepoints plain text; secondary phone +91[6-9][0-9]{9}, differs primary, AES256GCM. Max10 active links, HTTPS, approved platforms/domain checks, no DNS lookup; parent lock for count. JPEG/PNG/WebP max5MiB, decode safely and reencode512x512 WebP UUID filename, persistent volume; coordinate file write and DB update with orphan cleanup. Old files retention unresolved.

## Dashboard and history
Session identity only; ACTIVE/INACTIVE nondeleted with unrestricted session; blocked/deleted/revoked401, forced password change403. Dashboard lifetime and currentMonth IST boundaries, counts and signed gross/commission/net INR; Payment financial-summary owns ledger values. Deadline10s. No settlement claim from entitlement.
Transaction DTO:
```json
{"orderId":"550e8400-e29b-41d4-a716-446655440002","appreciation":{"name":"Coffee","amountInPaise":10000},"financials":{"grossAppreciationInPaise":10000,"platformCommissionInPaise":1000,"netEarningsInPaise":9000,"currency":"INR"},"appreciator":{"name":null,"phone":null,"message":null,"anonymous":true},"paymentStatus":"SUCCESSFUL","createdAt":"2026-12-15T06:00:00Z","completedAt":"2026-12-15T06:02:00Z"}
```
List data {transactions:[DTO],pagination:{limit,hasMore,nextCursor}}. Limit1–100 default20; signed cursor owned by Order. Detail generic404 missing/unowned/unsuccessful. Sequential Order GET then Payment POST financial-summary with exact order IDs; skip Payment on empty or failure. Validate exact ID set, ownership, currency and signed arithmetic, preserve ordering; no partial or zero substitution. Three logical SELECTs nonempty, two empty across services; no cross-DB access. 15s overall, Nginx120/min/IP, Contributor60/min/session contributor, internal300/min/caller. Internal invalid request/auth/500/malformed ->502, 404 detail ->404, invalid cursor ->400, exhausted429/503 ->503, 504 ->504; internal auth failure never logs out browser. Frontend memory only, manual load more/retry, clear on logout/account switch, no polling.

CAPI19 deferred: mutually exclusive username or contributorId query; provisional {contributorId,username,fullName,eligible}. Never deploy permissive stub. Account verification required before final contract.

## Tests
Planned counts CAPI01 28,03 54,04 36,05 48,06 52,07 96,08 67,09 160,16 153,17 232,18 200. Cover strict inputs, CSRF/session fixation, lock races, file validation, ownership, cursor tampering, consent, signed financial adjustments, exact ID sets, no partial enrichment, timeouts, log redaction. Counts are scenario budgets, not executed tests.
