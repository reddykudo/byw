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
# Order Service API
All routes use common API.md rules. Eight endpoints; OAPI06 merged into OAPI04. Public endpoints anonymous, no session/CSRF. Internal history Contributor only; payment events Payment only.

| ID | Method and path | Success code |
|---|---|---|
| OAPI01 | GET /api/v1/appreciation-items | 200 APPRECIATION_ITEMS_FETCHED |
| OAPI02 | POST /api/v1/orders/price-preview | 200 PRICE_PREVIEW_FETCHED |
| OAPI03 | POST /api/v1/orders | 201 ORDER_CREATED / 202 ORDER_PROCESSING |
| OAPI04 | GET /api/v1/orders/{orderId} | 200 ORDER_FETCHED |
| OAPI05 | POST /api/v1/orders/{orderId}/retry | 200 PAYMENT_RETRY_READY / ORDER_ALREADY_PAID; 202 PAYMENT_RETRY_PROCESSING |
| OAPI07 | GET /internal/v1/contributors/{contributorId}/transactions | 200 TRANSACTIONS_FETCHED |
| OAPI08 | GET /internal/v1/contributors/{contributorId}/transactions/{orderId} | 200 TRANSACTION_FETCHED |
| OAPI09 | POST /internal/v1/orders/payment-events | 200 PAYMENT_EVENT_PROCESSED / PAYMENT_EVENT_ALREADY_PROCESSED |

## OAPI01 catalogue
Data {items:[{id,name,icon,priceInPaise}],currency:"INR"}. Active nondeleted only, price ASC,name ASC,id ASC; max20 active. Empty list200. No body/query, pagination, cache or downstream. One read-only SELECT READ COMMITTED. 400/405/429/500/503; Nginx120/min/IP.

## OAPI02 price preview
Request {appreciationItemId:UUID}; response {appreciationItemId,name,icon,priceInPaise,estimatedGatewayFeeInPaise,estimatedGatewayTaxInPaise,totalPayableInPaise,currency}. Latest active item, whole rupee price. Payment fee estimate internal POST; no commission calculation, writes, locks, preview token or idempotency. One SELECT; 10s overall; Nginx60/min/IP; 1KiB body. 400/404/405/413/415/429/500/502/503/504.

## OAPI03 create order
Mandatory Idempotency-Key UUIDv4, 4KiB JSON, no query.
```json
{"username":"creator01","appreciationItemId":"550e8400-e29b-41d4-a716-446655440001","confirmedPricing":{"priceInPaise":10000,"estimatedGatewayFeeInPaise":205,"estimatedGatewayTaxInPaise":37,"totalPayableInPaise":10242,"currency":"INR"},"appreciator":{"name":"Sample","phone":"+919876543210","message":"Thank you"},"consent":{"sharingConsent":false,"whatsappConsent":true}}
```
Optional appreciator and consent objects; optional fields name50/message250 Unicode codepoints trimmed plain text, phone E164 Indian mobile, default consent false independently; WhatsApp true requires phone. Strict JSON. Username7–20 lowercase alphanumeric. Contributor eligibility fail closed; deterministic sandbox stub only. Item active/nondeleted rechecked under lock. Reconfirm all five price fields even reduction; 409 PRICE_CHANGED with fresh preview, explicit confirmation and fresh key. Commission active config exactly one, rate0–2000 bps, C=HALF_UP(A*rate/10000), E=A-C. Immutable 30min expiry. Encrypt PII per field AES256GCM nonce96/tag128, external versioned keys, AAD original order UUID+field+format/version; optional details row, consent version v1. Never send PII to Payment.

201 data {orderId,contributor:{username,fullName},appreciation:{itemId,name,icon},pricing:{priceInPaise,estimatedGatewayFeeInPaise,estimatedGatewayTaxInPaise,totalPayableInPaise,currency},status,checkout,createdAt,expiresAt}; checkout {provider,keyId,providerOrderId,amountInPaise,currency}, null if early success or unavailable. 202 only durable recoverable order; proposed same DTO with checkout:null. Reserve permanent operation-scoped key before external calls; duplicate409 IDEMPOTENCY_KEY_ALREADY_USED, no replay; metadata safe same-order ID/status. T1 reserve; outside eligibility; T2 item read; outside fee estimate and encrypt; T3 lock reservation/item FOR SHARE/commission advisory shared10001/config, revalidate, insert CREATED order/details/association/audit; outside Payment create; T4 lock reservation/order, validate payment association/revision, finalize without regression. Persist payment_order_id once. No network in tx. 30s overall, Payment read15s, Nginx10/min/IP burst3. Errors 400/404 CONTRIBUTOR_NOT_FOUND (proposed normalize unavailable contributor on create to this generic code)/405/409 PRICE_CHANGED,IDEMPOTENCY_KEY_ALREADY_USED,ORDER_EXPIRED/413/415/429/500/502/503/504. Consent-version change mechanism not finalized.

## OAPI04 status and receipt
Body/queryless GET; UUID possession is not authentication, no PII. Data {orderId,status,appreciation:{itemId,name},pricing, paymentStatus,retryAllowed,checkout,receipt,createdAt,expiresAt,completedAt,paymentDeadlineReached}. PaymentStatus NOT_STARTED/PROCESSING/CHECKOUT_READY/PAYMENT_IN_PROGRESS/FAILED/SUCCESSFUL/UNKNOWN. Checkout only unexpired PAYMENT_PENDING, authoritative ready and eligible; retryAllowed only CREATED unexpired authoritative NOT_STARTED/FAILED and safe eligibility. Receipt only local SUCCESSFUL: {referenceId:orderId,appreciationName,appreciationAmountInPaise,estimatedGatewayFeeInPaise,estimatedGatewayTaxInPaise,totalPaidInPaise,currency,paidAt}; historical receipt not GST invoice. Local SUCCESSFUL no Payment call. Otherwise read projection, close tx, GET Payment aggregate, bounded reread (max2 local reads), compare association/revision. Stale/unavailable/rate/timeout ->200 UNKNOWN with no checkout/retry; malformed/mismatch502. Verified Payment success before local commit -> paymentStatus SUCCESSFUL, local status unchanged, receipt null until event. No writes, no revision updates. 15s deadline; Nginx30/min/IP burst5, Bucket4j30/min/order+trusted IP burst5 TTL10m max100000. 400/404/405/429/500/502/503. Frontend immediate GET, poll 5s first30s,10s to120s,30s to300s then manual; one in flight, jitter, pause hidden/offline, stop actionable checkout/retry/receipt/resolved expiry. No browser proof of payment.

## OAPI05 retry
POST bodyless/queryless, fresh UUIDv4 Idempotency-Key per explicit retry; reuse same key after ambiguous transport. Only CREATED unexpired and authoritative definitive eligibility; no pending checkout, unresolved attempt, success, blocked contributor or expired. Preserve all snapshots, consent, UUID and expiry. 200 data {orderId,status,paymentStatus,appreciation:{itemId,name},pricing,checkout,paymentDeadlineReached,createdAt,expiresAt,completedAt}; 202 same shape checkout:null only durable processing. 200 ORDER_ALREADY_PAID if discovered during otherwise valid retry. 409 already successful at entry. Reserve key operation RETRY_PAYMENT; T2 read; outside eligibility; T3 lock reservation then order, associate reservation; outside Payment atomic retry with internal reservation UUID as key; T4 revalidate and finalize. No new attempt unless verified provider payment ID. No direct provider call. 30s deadline; Nginx10/min/IP, Bucket4j5/min/order burst5 TTL10m max100000, fail closed if bounded store exhausted (proposal). 400 INVALID_REQUEST/VALIDATION_FAILED/INVALID_IDEMPOTENCY_KEY; 404 ORDER_NOT_FOUND; 405; 409 IDEMPOTENCY_KEY_ALREADY_USED/ORDER_ALREADY_SUCCESSFUL/ORDER_EXPIRED/CONTRIBUTOR_NOT_AVAILABLE/CHECKOUT_ALREADY_AVAILABLE/PAYMENT_RETRY_NOT_ALLOWED/PAYMENT_RETRY_IN_PROGRESS; 413/429/500/502/503/504. Duplicate metadata only same order; no cross-order leakage. Recovery stale5m scheduler60s batch50 version fence; exact internal operation GET + aggregate; missing not proof, preserve uncertainty, same-key recovery only safe; alert15m/60m/24h. No elapsed-time automatic failure. Frontend sessionStorage pending key, explicit click, fresh GET before checkout, no auto POST on refresh, same-key recovery, BroadcastChannel best effort, no PII storage.

## Shared order state machine
CREATED->PAYMENT_PENDING on checkout authorized; CREATED/PAYMENT_PENDING->EXPIRED when deadline and no unresolved payment; PAYMENT_PENDING->CREATED on definitive failure before expiry; CREATED/PAYMENT_PENDING/EXPIRED->SUCCESSFUL on verified accepted capture. SUCCESSFUL terminal. Expiry scheduler60s batch100, same row lock, no network in tx; unresolved reconciles beyond expiry. No new attempts after deadline. Refund/chargeback historical success retained. Payment revision distinct from JPA version, never decreases.

## OAPI07/08 history
DTO {orderId,appreciation:{name,amountInPaise},appreciator:{name,phone,message,anonymous},paymentStatus:"SUCCESSFUL",createdAt,completedAt}. List data {transactions:[DTO],pagination:{limit,hasMore,nextCursor}}; detail data DTO. Only own successful historical orders, detail generic404 TRANSACTION_NOT_FOUND for missing/unowned/unsuccessful. List unknown contributor empty200. No finance, no downstream. List limit1–100 default20, cursor max2048, Base64URL(payload).Base64URL(HMAC-SHA256 over encoded payload), dedicated external >=256bit key, payload {version:1,contributorId,completedAt,orderId,filterHash:""}, no expiry, constant-time verify; cross-contributor invalid400 INVALID_CURSOR. Key rotation deferred. Keyset `(completed_at,id)<(:cursorCompletedAt,:cursorOrderId)` DESC both, limit+1, trim lookahead before decrypt; no count or cross-page snapshot. PostgreSQL UUID unsigned comparison, not Java signed compareTo. Detail no query/body.
```sql
SELECT o.id,o.contributor_id,o.item_name_snapshot,o.item_price_in_paise,
 o.status,o.currency,o.successful_payment_id,o.created_at,o.completed_at,
 COALESCE(d.sharing_consent,FALSE) AS sharing_consent,
 CASE WHEN d.sharing_consent IS TRUE THEN d.name_encrypted END AS name_encrypted,
 CASE WHEN d.sharing_consent IS TRUE THEN d.phone_encrypted END AS phone_encrypted,
 CASE WHEN d.sharing_consent IS TRUE THEN d.message_encrypted END AS message_encrypted
FROM orders o LEFT JOIN order_appreciator_details d ON d.order_id=o.id
WHERE o.contributor_id=:contributorId AND o.status='SUCCESSFUL';
```
Detail add `AND o.id=:orderId`, no LIMIT masking duplicates; list append keyset/order/limit. Existing partial history index and unique details.order_id. One SELECT read-only READ COMMITTED, materialize before close. Validate all rows ownership/status/accepted ID/positive whole rupee INR/historical name/timestamps/order uniqueness and ordering before decrypt; detail both UUIDs. Consent checked again in Java, decrypt only populated consented fields sequentially outside tx, max300 list/3 detail; anonymous iff all returned fields null. Explicit nulls, no partial response on crypto failure. Missing historical key/corrupt tag/format500, transient key/DB503, deadline504. No local retry/cache/writes/audit. 5s deadline SQL3s; shared 300/min caller bucket. 400/401/403/405/429/500/503/504; list invalid cursor400, detail404. Shared TransactionMetrics/Logger operation LIST/DETAIL, 25 combined events and 25 metric definitions; no IDs in labels. 404 expected no ERROR. Proposed p95 detail200ms/list max500ms; alert ownership/integrity/key missing critical, tag failure high, 5xx>5%5m min volume, abnormal auth/rate/404, latency thresholds. Consent withdrawal/access audit unresolved.

## OAPI09 payment events
POST /internal/v1/orders/payment-events; Payment only, 4KiB, strict JSON, no query or separate idempotency header. Common event {eventId,eventVersion:1,eventType,occurredAt,orderId,contributorId,paymentOrderId,paymentRevision,data}; all IDs UUIDv4, revision positive Long, UTC. SUCCESSFUL data {paymentId,paymentStatus:"CAPTURED",accepted:true,appreciationAmountInPaise,commissionAmountInPaise,contributorEntitlementInPaise,estimatedGatewayFeeInPaise,estimatedGatewayTaxInPaise,totalPaidInPaise,currency:"INR",capturedAt}. FAILED data {paymentId,paymentStatus:"FAILED",accepted:false,failureCode,failedAt,definitiveFailure,hasUnresolvedPayments,hasAcceptedPayment}. Failure code allowlist proposed PAYMENT_DECLINED/PAYMENT_FAILED/OTHER; no raw provider text. No fabricated attempt for creation failure. Exact seven financial snapshot properties for success; A=C+E,T=A+F+G, overflow safe. Payment owns provider verification. Lock order and validate contributor/payment aggregate association; payment_order_id nullable unique assign once. Missing association recover via authoritative GET outside tx, revalidate under lock; no blind assignment. Capture before creation or after event occurrence requires investigation; timestamp semantics/skew pending provider verification. completed_at = local confirmation time, not provider capture time.

Dedup: processed_events PK event_id, event_version, SHA256 payload_hash BYTEA32; canonical typed event UTF8 deterministic property order, UUID lowercase, UTC Instant, exact Long, no transport headers. Stable per schema version; permanent. Same UUID/hash200 duplicate, changed hash/type/order/version409. Atomic INSERT ON CONFLICT DO NOTHING RETURNING, compare existing record on conflict. No partial commit. Duplicate precheck may avoid order lookup; final atomic check required. New event with same payment still revision/state validated. Acknowledge only after commit.

Revision: stale failure no mutation but record; stale success same accepted ID on SUCCESSFUL acknowledge; different accepted ID conflict; stale success on nonterminal reconcile authoritative state outside tx. Equal revision consistent success may apply, contradictory evidence reconcile; newer valid evidence may advance revision even no state change; never regress revision or success. Gaps allowed. Authoritative revision must be >= current local and confirm accepted payment; revalidate after lock. No blind advance on inconsistent flags. Producer increments under aggregate lock on externally relevant state changes; outbox stores original revision.

### Remaining decisions OAPI09.06–17 (delegated design)
Success: exact association/snapshots, accepted capture, set status SUCCESSFUL, successful_payment_id once, completed_at injected Clock confirmation, revision max validated, update version. Same accepted payment no duplicate effects; different accepted payment409. Failure: only verified definitive failure with no accepted/unresolved payments and compatible current revision may reopen PAYMENT_PENDING->CREATED before expiry or ->EXPIRED after expiry. Other failures preserve state; contradictory current evidence reconcile. CREATED after expiry may expire only when no unresolved; EXPIRED unchanged. Never send failure notification. Late success: accept verified matching capture from EXPIRED even after deadline, no new checkout, record and alert if post-deadline capture; contributor blocked after capture does not erase money. No voluntary refund, unexpected captures require manual mandatory resolution.
Transaction: normal one short READ COMMITTED tx, lock order then reserve processed event then update order then notification job then audit; precheck duplicate by PK without lock, recheck atomic; no other order locks, no network. Recovery first tx read/lock then release without committed reservation, one authoritative GET (bounded safe retries), second tx revalidate. SQL3s lock2s, no local DB retries. On timeout/uncertain commit return transient and same event redelivery; duplicate resolves. Concurrent create/retry/expiry/event all use order lock and revision fence; creation/retry finalization must never overwrite success. Avoid lock inversion with idempotency reservation->order; event never locks idempotency. Unique successful_payment_id and payment_order_id enforce cross-order uniqueness.
WhatsApp: first transition SUCCESSFUL only, whatsapp_consent true and phone ciphertext present; insert unique order_id PENDING job atomically, no decrypt or send in event transaction. Worker claims SKIP LOCKED lease60s version fence; max3 safe attempts delays1m/5m; ambiguous delivery UNKNOWN no blind resend; SENT means provider accepted, not delivered. Missing consent skip. Audit only actual status transition, actor SYSTEM Payment Service, requestId/reason, allowlisted old/new status/payment ID/completedAt, no PII or raw payload. Revision-only update no state audit. Required audit/job failure rolls back all.
Recovery: Payment outbox same immutable event max10 safe attempts jitter30s–15m scheduler5s lease60s; 200 validated acknowledgement -> DELIVERED, transport/429/503/504 retry within policy; 500/502 bounded retry and alert, permanent400/401/403/404/409/413/415/405 -> FAILED/manual investigation (404 unexpected because Order committed before Payment). Never delete accepted payment or ledger, never invent new event ID to bypass conflict. Manual replay exact payload after fix, version-fenced; exhausted attempts escalate, not financial failure. 200 data {eventId,orderId,duplicate:boolean}; stale valid event uses PROCESSED duplicate:false. 409 PAYMENT_EVENT_CONFLICT/PAYMENT_ASSOCIATION_MISMATCH/PAYMENT_SNAPSHOT_MISMATCH/PAYMENT_REVISION_CONFLICT; 404 ORDER_NOT_FOUND; 400 INVALID_REQUEST/VALIDATION_FAILED; 401/403/405/413/415/429/500/502/503/504 common. No hashes or financial values in errors. 15s proposed overall event deadline (normal local path short; recovery GET fits remaining budget); internal300/min Payment identity burst25, 4KiB body/target, private route. Log event received/validated/duplicate/stale/applied/reconciled/rollback/conflict/outbox recovery with bounded eventType/outcome/revisionRelation labels; counters request outcomes, duplicate/conflict, stale, transitions, recovery, notification queued, DB failures; timers request/DB/recovery. Critical association/snapshot/accepted-ID conflict, missing event delivery, rollback trend; no routine payload or PII. Alert thresholds/collector pending.

### Test plan
Prior scenario budgets OAPI01 90,02 156,03 282,04 280,05 364,07 284,08 228 (planned, not run). OAPI09 proposed coverage: strict schema/UUID/Long overflow/unknown/duplicate fields; auth/rate/body limits; all snapshot mismatches; canonical fingerprint equivalence and changed payload; concurrent duplicate same/different orders; all four states x success/failure x stale/equal/newer; accepted-ID conflict; revision gaps; authoritative recovery unavailable/malformed/stale; early event before create response; late capture; expiry/retry races; rollback injection at each write; lost response after commit; WhatsApp consent combinations and unique job; audit redaction; outbox retry/exhaustion/manual replay; all HTTP codes; real PostgreSQL constraints/locks; no network in tx; no duplicate earnings/notifications; performance and deadline benchmarks. Use JUnit5/Mockito/MockMvc/Testcontainers/WireMock/jqwik, Vitest/Playwright for frontend. No tests executed.
# Payment Service API — delegated design baseline
Previously agreed inter-service contracts retained; new public verification/webhook and detailed aggregate semantics proposed. Provider verification pending. Payment owns provider evidence, accepted capture, ledger and outbox; never owns Order state or contributor PII.

| Method/path | Caller | Success |
|---|---|---|
| POST /internal/v1/payments/fee-estimate | Order | 200 PAYMENT_FEE_ESTIMATED |
| POST /internal/v1/payments/orders | Order | 201 PAYMENT_ORDER_CREATED / 202 PAYMENT_ORDER_PROCESSING (proposed) |
| GET /internal/v1/payments/orders/by-order/{orderId} | Order | 200 PAYMENT_ORDER_FETCHED |
| POST /internal/v1/payments/orders/by-order/{orderId}/retry | Order | 200 PAYMENT_RETRY_AUTHORIZED / PAYMENT_ALREADY_SUCCESSFUL; 202 PAYMENT_RETRY_PROCESSING |
| GET /internal/v1/payments/retry-operations/{retryOperationId} | Order | 200 PAYMENT_RETRY_OPERATION_FETCHED |
| POST /api/v1/payments/verify | public | 200 PAYMENT_VERIFIED / 202 PAYMENT_VERIFICATION_PENDING (proposed) |
| POST /api/v1/webhooks/razorpay | provider | 200 after durable receipt |
| POST /internal/v1/contributors/{contributorId}/transactions/financial-summary | Contributor | 200 TRANSACTION_FINANCIAL_SUMMARY_FETCHED |
| GET /internal/v1/contributors/{contributorId}/financial-summary | Contributor | 200 FINANCIAL_SUMMARY_FETCHED (proposed route) |

## Fee estimate
Request {appreciationAmountInPaise,currency:"INR"}; response same plus estimatedGatewayFeeInPaise,estimatedGatewayTaxInPaise,totalPayableInPaise. Positive whole rupee A, configured rates basis points f,g. Find smallest valid fixed point T=A+F+G, F=HALF_UP(T*f/10000), G=HALF_UP(F*g/10000); integer/BigDecimal overflow safe, bounded convergence and config validation. Example A10000,f200,g1800 -> F205,G37,T10242. No provider call, DB write or key. Rates illustrative not actual Razorpay quote. Reject invalid400, config500, deadline504.

## Create payment aggregate
Idempotency-Key = Order UUID, permanent CREATE_PAYMENT_ORDER. Request:
```json
{"orderId":"550e8400-e29b-41d4-a716-446655440002","contributorId":"550e8400-e29b-41d4-a716-446655440003","pricing":{"appreciationAmountInPaise":10000,"commissionAmountInPaise":1000,"contributorEntitlementInPaise":9000,"estimatedGatewayFeeInPaise":205,"estimatedGatewayTaxInPaise":37,"totalPayableInPaise":10242,"currency":"INR"},"expiresAt":"2026-12-15T06:30:00Z"}
```
201 data {paymentOrderId,orderId,status:"CREATED",checkout:{provider:"RAZORPAY",keyId,providerOrderId,amountInPaise,currency},paymentRevision} (revision field proposed required to align OAPI04). 202 durable processing same IDs/status/revision checkout:null. Validate exact snapshots, expiry and identity; unique order_id, provider ID unique; reserve key and aggregate before provider call. Claim INITIATED->CREATING with version fence, commit, call provider, finalize under lock. UNKNOWN on ambiguous response; no blind retry. Definitive noncreation only permits retry. Duplicate409 with safe association; caller GET recovery, no replay. 30s overall Order budget, internal response15s, provider10s. 400/401/403/409/429/500/502 INVALID_PROVIDER_RESPONSE/503/504. No network in tx.

## Aggregate status
GET body/queryless. Proposed complete data:
```json
{"orderId":"550e8400-e29b-41d4-a716-446655440002","paymentOrderId":"550e8400-e29b-41d4-a716-446655440004","contributorId":"550e8400-e29b-41d4-a716-446655440003","paymentStatus":"CHECKOUT_READY","paymentRevision":2,"retryAllowed":false,"checkout":{"provider":"RAZORPAY","keyId":"rzp_test_example","providerOrderId":"order_example","amountInPaise":10242,"currency":"INR"},"acceptedPayment":null,"pricing":{"appreciationAmountInPaise":10000,"commissionAmountInPaise":1000,"contributorEntitlementInPaise":9000,"estimatedGatewayFeeInPaise":205,"estimatedGatewayTaxInPaise":37,"totalPayableInPaise":10242,"currency":"INR"},"expiresAt":"2026-12-15T06:30:00Z"}
```
acceptedPayment when present {paymentId,paymentStatus:"CAPTURED",accepted:true,amountInPaise,currency,capturedAt}. One consistent DB snapshot, no provider call or mutation. Status NOT_STARTED/PROCESSING/CHECKOUT_READY/PAYMENT_IN_PROGRESS/FAILED/SUCCESSFUL/UNKNOWN derived from aggregate and attempts; never infer retry from missing row. 404 PAYMENT_ORDER_NOT_FOUND. Checkout only safe unexpired; retryAllowed advisory definitive no unresolved/accepted and safe provider state. 5s deadline. Exact snapshot/association supports OAPI09 recovery.

## Retry authorization
POST by-order/{orderId}/retry; internal Idempotency-Key = persisted Order retry reservation UUID. Request {contributorId,pricing:<same seven fields>,lastAppliedPaymentRevision,expiresAt}. Under aggregate lock validate snapshots, expiry, revision, no accepted/unresolved, no active checkout or processing retry. P08 partial unique processing retry per aggregate. Reuse existing provider order if supported; only definitive noncreation permits new provider create. 200 data {paymentOrderId,orderId,paymentStatus:"CHECKOUT_READY",paymentRevision,checkout}; PAYMENT_ALREADY_SUCCESSFUL returns authoritative accepted evidence, checkout:null; 202 processing same association, checkout:null. 409 duplicate/retry not allowed/checkout already available/retry in progress/payment order expired/payment snapshot mismatch; 404 missing aggregate; common errors. Exact operation GET data {retryOperationId,orderId,paymentOrderId,operationStatus:PROCESSING|COMPLETED|FAILED}; 404 missing not proof. No automatic new key. Durable recovery, same version fencing as creation. Provider reuse/duplicate capture behaviour sandbox gate.

## Public checkout verification (proposed)
POST JSON {orderId,providerOrderId,providerPaymentId,providerSignature}; no session/CSRF, 4KiB, Nginx10/min/IP and bounded per-order limiter5/min proposed. Lookup stored aggregate by order UUID, compare provider order ID, verify HMAC using stored ID; fetch provider payment/order as necessary, validate association/amount/currency/capture. Never trust browser success. 200 PAYMENT_VERIFIED data {orderId,paymentStatus:"SUCCESSFUL"} only accepted verified capture; 202 PAYMENT_VERIFICATION_PENDING data {orderId,paymentStatus:"PAYMENT_IN_PROGRESS"|"UNKNOWN"} only durable recovery; 400 malformed/signature invalid,404 unknown,409 association/amount conflict,429/502/503/504. No checkout secret or PII in response. Webhook may win race; same acceptance transaction. Frontend GET Order status after callback, receipt only local success. Verification must allow late evidence after expiry, not new attempts.

## Razorpay webhook (proposed)
POST raw body, X-Razorpay-Signature, X-Razorpay-Event-Id where supplied. Verify raw bytes HMAC with separate webhook secret before parsing/persisting; constant-time compare. Proposed 256KiB body limit, provider-specific rate limit calibrated before live. Allowlisted event types payment.captured/payment.failed/payment.authorized and order.paid subject to provider verification. Store sanitized allowlist, dedup provider event ID or deterministic fallback hash when absent (verify provider semantics); conflicting duplicate alert. 200 after durable insert/identical duplicate, invalid signature400, DB unavailable503; no success acknowledgement before commit. Worker SKIP LOCKED lease60s version fence scheduler5s max6 attempts jitter30s–15m; verify provider evidence outside tx, then lock aggregate and persist. Unsupported valid event acknowledge without business effects (proposal). Never store raw PII or signatures. Unknown provider association durable investigate, no fabricated order.

## State and financial acceptance
Payment aggregate INITIATED->CREATING->CREATED/UNKNOWN/FAILED; UNKNOWN->CREATED/CREATING/FAILED only authoritative resolution; FAILED->INITIATED only definitive noncreation; CREATED->PAID terminal. Attempt PENDING->AUTHORIZED/CAPTURED/FAILED; AUTHORIZED->CAPTURED/FAILED; FAILED->AUTHORIZED/CAPTURED verified late; CAPTURED terminal. Only actual verified provider payment ID creates attempt. Under aggregate lock, record every verified capture; accept only matching order/amount/INR and one accepted per aggregate (partial unique). Atomic accepted attempt + parent PAID + revision + immutable financial transaction/entries + payment event + outbox. Unexpected extra/mismatch capture record UNEXPECTED_CAPTURE, no duplicate entitlement/commission, critical manual resolution. Refund/chargeback/correction append signed ledger, no historical order regression. Actual fee/tax unknown not zero; adjustments separate. Revision increments on externally relevant aggregate changes, not read/delivery/no-op; original revision frozen in event. Failure outbox flags reflect aggregate at revision, not just attempt; never fabricate payment ID. Event timestamp source must be verified; no invented provider capture time. Outbox OAPI09 contract in ORDER_API.md.

## Financial summaries
POST batch {orderIds:[UUID]} unique1–100, 8KiB, caller Contributor; response {currency:"INR",transactions:[{orderId,grossAppreciationInPaise,platformCommissionInPaise,netEarningsInPaise}]}. Filter contributor and accepted CAPTURED attempt; grouped signed entries from PAYMENT_CAPTURE/REFUND/CHARGEBACK/FINANCIAL_CORRECTION; net CONTRIBUTOR_ENTITLEMENT, commission PLATFORM_COMMISSION, gross=sum; exclude gateway and unexpected capture. Exact ID set required, missing/mismatch generic404 or integrity500 as appropriate; never zero-fill. GET dashboard optional paired periodStart/periodEnd UTC half-open, lifetime if absent; proposed data {currency,transactionCount,grossAppreciationInPaise,platformCommissionInPaise,netEarningsInPaise}; IST month boundaries calculated by Contributor. Proposed count accepted captures by capture time, adjustments attributed to original capture cohort; confirm accounting policy before live. One read-only grouped SELECT each, SQL3s, 5s deadline. No settlement inference.

## Acceptance tests
Provider mock and sandbox, strict validation, fee fixed-point/overflow, unique aggregate, same-key recovery, lost provider response, UNKNOWN never blindly retried, all state transitions, concurrent verification/webhook, late capture, mismatched amount/currency, duplicate capture ledger, revision monotonicity, atomic outbox rollback, signed summaries, cross-contributor isolation, no PII, timeout and rate limits. No tests executed. Settlement and live payments blocked.
# Razorpay outbound API — sandbox integration proposal
Provider-specific adapter only; no Razorpay DTOs outside Payment Service. Base https://api.razorpay.com/v1, Basic Auth key ID/key secret, HTTPS, external test credentials. These are known integration patterns, not freshly verified documentation or tested guarantees. Check official https://razorpay.com/docs/api/ before implementation.

| Adapter operation | HTTP |
|---|---|
| createOrder | POST /orders |
| fetchOrder | GET /orders/{providerOrderId} |
| fetchPayment | GET /payments/{providerPaymentId} |
| listOrderPayments (proposed reconciliation) | GET /orders/{providerOrderId}/payments |

Create request {amount:10242,currency:"INR",receipt:"550e8400-e29b-41d4-a716-446655440002",partial_payment:false}; receipt internal order UUID, no PII. Validate response id/entity/amount/currency/receipt/status; tolerate unknown fields, reject missing required or mismatches. Receipt correlation is not guaranteed idempotency. Do not assume lookup by receipt is complete or reliable. Persist local aggregate before outbound call; unknown response -> UNKNOWN, reconcile, never blindly create again. Fetch response payment id/order_id/amount/currency/status/captured and relevant verified timestamps; require matching stored order and captured status, not authorization alone. Actual fee/tax optional verified evidence; unknown remains unknown. Capture mode and exact capture timestamp availability require provider verification; no automatic manual capture endpoint in this baseline.

Checkout receives public keyId, providerOrderId, amount, currency. Browser returns razorpay_order_id, razorpay_payment_id, razorpay_signature; map to internal verify DTO. HMAC-SHA256 over stored provider order ID + literal `|` + payment ID with API secret, constant-time comparison of decoded signature. Signature alone does not establish captured amount or acceptance. Webhook HMAC-SHA256 over exact raw body using separate webhook secret; verify before parsing. Key rotation must retain appropriate historical webhook secret during delivery overlap; operational policy pending. No secrets in browser/logs. Webhook endpoint public HTTPS tunnel for sandbox only; verify event IDs and retries against provider docs.

Connect2s/read10s; safe GET max2 additional retries jitter200ms–2s within caller deadline; POST create no blind retry on timeout/5xx/ambiguous response. Normalize provider errors to definitive noncreation only with documented evidence, transient/unknown otherwise. No raw provider error to public client. Provider adapter interface createOrder/fetchOrder/fetchPayment/listOrderPayments; normalized records, separate Razorpay client DTOs, external config. No direct provider calls from Order/Contributor.

Sandbox checklist: test keys, create order, successful test payment, failed payment, checkout signature, raw webhook signature, duplicate webhook, provider order reuse, interrupted create response, amount/currency mismatch, expiry/late capture, repeated checkout/extra capture, fee/tax evidence, provider order discovery. Manual test payment previously succeeded; this does not establish backend implementation or provider guarantees. Use simulations for cases sandbox cannot reproduce. Live Route/split/instant settlement, KYC, personal bank eligibility, refunds and tax unresolved; do not enable live credentials.
# Inter-service contracts and implementation gates
Read API.md, CONTRIBUTOR_API.md, ORDER_API.md, PAYMENT_API.md, RAZORPAY_API.md. No cross-database queries. Three independent Maven services, one PostgreSQL instance with separate DBs/users, Flyway, Hibernate validate, Docker Compose private network, Nginx public HTTPS. No broker V1.

| Caller -> owner | Contract |
|---|---|
| Order -> Contributor | GET eligibility by username OR contributorId (deferred; deterministic sandbox stub) |
| Order -> Payment | POST fee-estimate; POST orders; GET orders/by-order/{orderId}; POST retry; GET retry-operations/{id} |
| Payment -> Order | POST payment-events, durable outbox |
| Contributor -> Order | GET transaction list/detail |
| Contributor -> Payment | POST transaction financial-summary; GET dashboard financial-summary |
| Payment -> Razorpay | Adapter only |

All internal calls scoped X-Internal-API-Key and X-Request-ID. No PII sent to Payment. Order history returns only consented details to Contributor. No network inside local DB transactions. Caller validates response envelope, code, IDs, exact monetary snapshots, currency and revision; malformed502. Deadline budgets include retries and enrichment. Outbox at least once, idempotent committed effects; same immutable event ID/payload, no distributed transaction. Order creation committed before Payment mutation. Payment acceptance and ledger/outbox committed before Order success. Order receipt after local event commit. Reconcile unresolved beyond expiry; never reopen success. Financial reversal is separate ledger adjustment.

## Required schema amendments to DATABASE.md
These are design amendments, not executed migrations. Original DATABASE.md remains unchanged.
```sql
-- Order DB
ALTER TABLE orders ADD COLUMN last_applied_payment_revision BIGINT NOT NULL DEFAULT 0 CHECK (last_applied_payment_revision >= 0);
ALTER TABLE orders ADD COLUMN payment_order_id UUID UNIQUE;
ALTER TABLE processed_events ADD COLUMN event_version INTEGER NOT NULL CHECK (event_version > 0);
ALTER TABLE processed_events ADD COLUMN payload_hash BYTEA NOT NULL CHECK (octet_length(payload_hash)=32);
-- Payment DB
ALTER TABLE payment_orders ADD COLUMN payment_revision BIGINT NOT NULL DEFAULT 0 CHECK (payment_revision >= 0);
ALTER TABLE payment_orders ADD COLUMN appreciation_amount_in_paise BIGINT NOT NULL CHECK (appreciation_amount_in_paise > 0 AND appreciation_amount_in_paise % 100 = 0);
ALTER TABLE payment_orders ADD COLUMN commission_amount_in_paise BIGINT NOT NULL CHECK (commission_amount_in_paise >= 0);
ALTER TABLE payment_orders ADD COLUMN contributor_entitlement_in_paise BIGINT NOT NULL CHECK (contributor_entitlement_in_paise > 0);
ALTER TABLE payment_orders ADD COLUMN estimated_gateway_fee_in_paise BIGINT NOT NULL CHECK (estimated_gateway_fee_in_paise >= 0);
ALTER TABLE payment_orders ADD COLUMN estimated_gateway_tax_in_paise BIGINT NOT NULL CHECK (estimated_gateway_tax_in_paise >= 0);
ALTER TABLE payment_orders ADD COLUMN expires_at TIMESTAMPTZ NOT NULL;
ALTER TABLE payment_orders ADD CHECK (appreciation_amount_in_paise::numeric = commission_amount_in_paise::numeric + contributor_entitlement_in_paise);
ALTER TABLE payment_orders ADD CHECK (amount_in_paise::numeric = appreciation_amount_in_paise::numeric + estimated_gateway_fee_in_paise + estimated_gateway_tax_in_paise);
CREATE UNIQUE INDEX uq_payment_retry_processing ON idempotency_keys(payment_order_id) WHERE operation='RETRY_PAYMENT' AND status='PROCESSING' AND payment_order_id IS NOT NULL;
```
Update P08 operation CHECK to CREATE_PAYMENT_ORDER/RETRY_PAYMENT; inspect actual constraint name before migration. Immutable payment_order_id null->assigned once, financial snapshots/expiry immutable, revision monotonic. Integrate into initial migrations if empty; populated DB needs explicit backfill, never fabricate values. C06 deferred do not migrate. Verify existing history partial index and unique constraints. No new tables. Existing audit allowlists must include approved association/state fields without PII.

## Codex implementation sequence
1. Read source requirements/architecture/database/decisions and API bundle; reconcile documented amendments, generate AGENTS.md and task checklist.
2. Common envelope, strict validation, security, correlation, config, migrations, Testcontainers.
3. Contributor auth/profile/public; sandbox eligibility stub isolated.
4. Order catalogue/preview and Payment fee estimate.
5. Payment aggregate/create adapter and Order creation with idempotency.
6. Verification/webhook/ledger/outbox and OAPI09 atomic processing.
7. Status/retry/recovery/expiry, frontend checkout.
8. History/dashboard financial summaries and consent enforcement.
9. WhatsApp worker, observability, end-to-end tests, OpenAPI/Postman generated from actual contracts.
10. Resolve production gates before live deployment.

## Release gates
JUnit5 Mockito MockMvc Spring Security Test PostgreSQL Testcontainers WireMock jqwik Maven Surefire/Failsafe; Vitest Playwright; deterministic Clock and concurrency barriers/fault injection. Verify all response codes, strict schemas, real indexes and lock timeouts, zero cross-owner disclosure, all consent combinations, no PII logging, no network in transaction, same-key recovery, duplicate/out-of-order/late events, one accepted capture, no duplicate ledger/notification, actual provider behaviour, benchmark and deadline enforcement. No test counts are executed results. Proposed contracts and route names must be reviewed against implementation; no machine-readable OpenAPI generated yet.

## Outstanding decisions
C06/CAPI19 account verification, legal business/payment flow and RBI/provider approval, Razorpay Route/split/instant settlement and failed payout recovery, mandatory refund/chargeback operations, GST/TDS/invoice policy, actual fee variance allocation, consent withdrawal/retention/erasure, historical key and credential rotation, internal TLS/mTLS, precise header limits, alert collection/retention/delivery, provider timestamp semantics and clock skew, exact provider retry/discovery guarantees. No live payments until resolved.
