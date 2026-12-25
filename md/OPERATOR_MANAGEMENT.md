# Sandbox operator management (Phase 5.2)

This approved extension replaces manual database onboarding. One named operator
maps to one Cloudflare Access identity and one dedicated server credential.
Bank decisions remain separate. No public access to internal routes.

The operator browser uses /api/v1/operator on goat.arsr.shop. The same suffixes
under /internal/v1/operator are private to Contributor Service. All API responses
use the existing ApiResponse format, including Worker denials. Cloudflare Access
challenges outside the application and HTML navigation are separate.

    {"success":true,"code":"CONTRIBUTOR_STATUS_UPDATED","message":"Contributor status updated.","data":{"contributorId":"550e8400-e29b-41d4-a716-446655440001","username":"exampleuser","fullName":"Example User","categoryId":"42b13a8f-fe35-4987-8124-8d5746c3651c","status":"ACTIVE","version":1},"errors":[],"requestId":"550e8400-e29b-41d4-a716-446655440001","timestamp":"2026-12-24T00:00:00Z"}
    {"success":false,"code":"CONFLICT","message":"Conflict","data":null,"errors":[{"field":null,"code":"CONFLICT","message":"Conflict"}],"requestId":"550e8400-e29b-41d4-a716-446655440001","timestamp":"2026-12-24T00:00:00Z"}

Optional metadata follows the shared contract. Return X-Request-ID and no-store.
400 INVALID_REQUEST, 401 UNAUTHENTICATED, 403 FORBIDDEN, 404 NOT_FOUND,
409 CONFLICT for duplicates, stale versions or illegal transitions, 429 for
throttling and 5xx for unavailable dependencies. Never retry writes automatically.

| Method and suffix | Input | Success data |
|---|---|---|
| GET /categories | none | categories with categoryId, name |
| GET /contributors | optional username prefix and page (zero based, 20 rows) | contributors, hasMore |
| GET /contributors/{id} | none | contributorId, username, fullName, categoryId, status, version |
| POST /contributors | username, fullName, email, primaryPhone, optional secondaryPhone and biography, categoryId, picture (base64 JPEG/PNG/WebP up to 5 MiB decoded), reason | 201 contributorId and initialPassword |
| PATCH /contributors/{id} | fullName, categoryId, version, reason | updated contributor |
| PATCH /contributors/{id}/status | status, version, reason | updated contributor |
| POST /contributors/{id}/password-reset | version, reason | contributorId and initialPassword |

Only create and reset return a password, once. Use an approved secure handoff.
Search exposes no contact fields. Contact recovery and exceptional username
reassignment require separate identity proof and are outside this console.
New accounts start INACTIVE. Allow ACTIVE ↔ INACTIVE, either to BLOCKED,
and BLOCKED to INACTIVE. Block and reset revoke stored sessions. Reset does
not unblock accounts. No status action approves a bank account.
V6 extends column grants and audit validation for those writes only.

## Response contract and operational boundaries

The approved V1 addition covers sandbox management for a single named operator.
The original read-only overview still works without management credentials.
Browser requests carry no service key. Access identity must exactly match
OPERATOR_EMAIL. A dedicated key maps that single identity to the configured
CONTRIBUTOR_MANAGER_ID. Never share the key among operators. Multi-operator
delegation needs separate identity mappings. Metadata, when present, is
preserved. These are the success codes in the order of the table above.

- CATEGORIES_FETCHED
- CONTRIBUTORS_FETCHED
- CONTRIBUTOR_FETCHED
- CONTRIBUTOR_CREATED
- CONTRIBUTOR_UPDATED
- CONTRIBUTOR_STATUS_UPDATED
- CONTRIBUTOR_PASSWORD_RESET

Status and edit return the complete contributor summary. Example status request
and response data follow. The body contains no operator identity.

    {"status":"ACTIVE","version":0,"reason":"Manual review complete"}
    {"contributorId":"550e8400-e29b-41d4-a716-446655440001","username":"exampleuser","fullName":"Example User","categoryId":"42b13a8f-fe35-4987-8124-8d5746c3651c","status":"ACTIVE","version":1}

Names are limited to 150 characters. Usernames use 7–20 lowercase letters
and digits. Phones use +91 and ten digits, starting with 6–9. Biography
is limited to 100 characters. Reasons must fit 200 characters and 240 UTF-8
bytes. Store the encrypted reason using the contributor ID and operatorReason
purpose. Never include passwords or contact information in reasons. JSON
requests are limited to 7 MiB for creation and 4096 bytes for other writes.
Duplicate or stale requests get 409. Check the directory after an ambiguous
response. Reset only after independently verifying the recipient's identity.
Do not send passwords to an unverified destination. No password recovery by
replaying a request. Block and reset delete existing Spring Session rows.
Audit transactions cover writes. The existing contributor.operation meter covers
controller, service and repository outcomes. Operator reads use request logs,
not a durable per-record read audit.

## Manual deployment order

1. Back up contributor_db and the existing JAR, NGINX files and Worker versions.
   Validate PostgreSQL migration history. Apply V6 through the existing Flyway
   contributor_migration process and validate again. Runtime uses contributor_runtime.
2. In the Contributor Service runtime environment set CONTRIBUTOR_MANAGER_ID to
   a stable non-email operator identifier beginning with a letter, up to 64
   letters, digits, dots, dashes or underscores. Set MANAGER_TO_CONTRIBUTOR_KEY
   to a distinct random 32-byte base64url value without padding. Keep secrets
   outside source control. This scope is separate from the bank review key.
   Deploy the sandbox JAR and verify local health before changing ingress.
3. Install infra/aws-five/operator.inc under /etc/nginx/byw and include it in
   the loopback server as shown in byw.conf. Inspect the live diff before
   reloading. Run nginx -t and reload only on success. No new tunnel hostname,
   database user, public listener or security-group rule is needed.
4. Deploy the contributor Worker first with its updated entry.js and existing
   public default handler. Its OperatorOrigin named entrypoint is callable only
   through a service binding. It forwards an allowlisted path to the existing
   tunnel origin. The browser-facing contributor Worker rejects these paths.
   Keep the operator Worker on its existing public fetch mode for the overview.
5. Require MFA for the designated identity across the entire operator hostname.
   Email OTP alone is insufficient. Confirm a different identity is denied.
   Follow the operator README for the opt-in binding config and runtime secrets.
   Verify origin and CSRF rejection and public route denial before onboarding anyone.
6. Use a new sandbox fixture to check upload and WebP retrieval on Linux, login
   while inactive, activation, public profile, block and reset. Check audit IDs
   and no payment eligibility without an approved account. Leave the existing
   dummy contributor, payments and bank records untouched.

To disable management remove MANAGEMENT_ENABLED, confirm the directory and APIs
deny access, then revoke the scoped key on both ends. Restore the previous
Worker versions and NGINX files as needed. Keep V6 and audit history intact.
Do not roll back by deleting contributors or editing Flyway history.

## Local verification

Run mvn -o -B -Psandbox package and bash scripts/check-operator.sh from
services/contributor_service with PostgreSQL 18 tools available. The latter
creates a disposable loopback cluster and verifies eight operator audit rows.
On Darwin arm64 the test replaces image storage because the existing native
WebP encoder is missing. Use Linux for the real image path. Run npm test in
each frontend, npm run build in arsr-contributor, and run
node infra/aws-five/check-operator-ui.mjs from the parent checkout with the
contributor Playwright dev dependencies and Chromium installed. This last
cross-project test uses mocked responses and adds no runtime dependencies.

## Phase 5.3 · Sandbox bank review

Use Contributors → Bank reviews on goat.arsr.shop. This is a separate permission
for the same named operator. The browser never receives service keys, holder
names, complete account numbers, encrypted fields or audit reasons from the server.
Identify the submission by its reference and check ownership privately. A masked
number alone cannot establish ownership. If evidence is missing, leave it pending
or reject with a reason. No verification provider or transfer is involved.

The existing private binding maps the following suffixes from /api/v1/operator
to /internal/v1/operator. Both use the envelope and error rules above.

* GET /payment-accounts returns PAYMENT_ACCOUNT_QUEUE_FETCHED with accounts,
  page and hasNext. Exact username is optional (7–20 lowercase letters or
  digits). Page starts at 1, up to 99999, 20 accounts per page, oldest first.
  Filter values are PENDING (default), REJECTED, ACTIVE, BLOCKED, INACTIVE
  and ALL. The first two match verification, the next three match account
  status. A blocked pending account needs unblocking before a decision.
  Use filter=ALL with username to see retained accounts and their latest
  timestamps. This is account history, not an audit log export.
* Each row has contributorId, username, contributorStatus, account (existing
  masked response), revision, activeLastFour, paymentEligible and reason.
  Eligibility describes the contributor across accounts. A pending replacement
  can coexist with eligibility through an approved destination.
* PATCH /contributors/{contributorId}/payment-accounts/{paymentAccountId}
  accepts verificationStatus, status, reason (required, max 300 UTF-8 bytes)
  and the revision string returned by the queue. Returns PAYMENT_ACCOUNT_UPDATED
  with the masked account. Refresh the queue after saving. Missing revision
  returns 400. A changed contributor, target or current destination returns
  409. The revision is a concurrency check, never authorization. Re-read
  before retrying any uncertain result.

The existing Contributor payment account transition rules apply. Verify only
leaves the account inactive. Verify and activate also deactivates any previous
destination under the same contributor lock and transaction. Rejection is final.
Unblock restores inactive status. Approval never changes historical order or
payment references. The original direct internal review endpoint remains
compatible and is never routed by the dashboard. No migration beyond V6.

### Manual rollout

1. Keep MFA for the entire operator hostname. Configure CONTRIBUTOR_OPERATOR_ID
   with the named audit identity and OPERATOR_TO_CONTRIBUTOR_KEY with a separate
   random base64url credential (43–128 characters) in the protected Contributor
   environment. Do not reuse manager or Order credentials. Deploy the updated
   sandbox JAR and check readiness. Keep the previous JAR and environment.
2. Back up and replace /etc/nginx/byw/operator.inc from infra/aws-five,
   run nginx -t and reload on success. Keep the existing loopback listener.
3. Deploy arsr-contributor with the updated OperatorOrigin entrypoint before
   arsr-operator using wrangler.management.jsonc. Preserve existing runtime
   secrets and flags. Add the same OPERATOR_TO_CONTRIBUTOR_KEY as a secret
   only on arsr-operator and set BANK_REVIEW_ENABLED=true last.
4. Verify public denial and manager-only denial. In the MFA session use a
   disposable sandbox contributor to check replacement, stale decisions,
   eligibility and encrypted audit entries. No real bank or payment data.
5. Disable the flag first to roll back. Remove the Worker bank key and revoke
   its backend credential if no other authorized client uses it. Restore the
   previous artifacts if needed. Preserve historical decisions and audit rows.

## Phases 5.4 and 5.5 · Global catalogue and commission

The approved sandbox pricing workflow replaces direct SQL for routine item and
commission changes (CAT-01 through CAT-06, ORD-03, PAY-03 and PAY-06). The
Order Service owns both settings. Existing public endpoints and financial
snapshots stay unchanged. No provider, payout or settlement operations occur.

Open Contributors → Items and commission at https://goat.arsr.shop/pricing.
The browser uses /api/v1/operator and the existing private binding and NGINX
map only these suffixes to Order /internal/v1/operator. Same envelope,
request IDs, no-store, error mapping and origin/CSRF rules as above. No
query parameters. Use JSON writes up to 4096 bytes.

| Method and suffix | Body | Response data |
|---|---|---|
| GET /pricing | none | 200 PRICING_FETCHED with items and commissions |
| POST /items | name, icon, priceInPaise, active, reason | 201 APPRECIATION_ITEM_CREATED with id |
| PATCH /items/{itemId} | all create fields and observed version | 200 APPRECIATION_ITEM_UPDATED with id |
| POST /commissions | expectedId of current rate, commissionRateBps, reason | 201 COMMISSION_CREATED with id |

Items contain id, name, icon, priceInPaise, active and version. Use a unique
case-insensitive name (1–25 characters), one emoji and positive whole rupees
expressed as integer paise. The existing catalogue limit is 20 active items.
Deactivate or reactivate by editing. No delete route. New items default to
inactive in the form. Confirm changes before saving.

The commission history includes id, commissionRateBps, effectiveFrom and
effectiveUntil. An open interval is current. Supply no expectedId only when
initializing an empty table. Integer basis points range from 0 through 2000
(0–20%). The new rate takes effect immediately on the appreciation amount,
excluding gateway charges. Existing orders and retries retain their snapshots.
Every write requires a nonblank single-line reason of at most 300 characters.
Order audit stores that reason as text. Never include personal or bank details.
Invalid input returns 400. Duplicate names, stale edits, missing item targets,
unchanged submissions and exceeding the active limit return 409. Refresh and
review current data before resubmitting. Never automatically retry writes.

Order V6 grants runtime execution of two fixed SQL functions. Direct pricing
table grants are unchanged. Audit requires operator identity, request ID and
reason on pricing writes. The advisory lock 10002 serializes catalogue writes.
Commission replacement uses 10001 exclusively to coordinate with checkout's
shared lock. Closing the old period and opening the new one share a timestamp
and a transaction. No historical rate is overwritten or deleted.

## Combined sandbox rollout for 5.3–5.5

Use this sequence once in place of the standalone bank rollout above.

1. Retain Access MFA and the exact operator email policy. Back up order_db,
   both service JARs and environments, operator.inc and Worker versions.
   Keep BANK_REVIEW_ENABLED and PRICING_ENABLED off. Check the running
   Contributor database already has its own V6 operator management migration.
2. In services/order_service use the existing verified TLS tunnel and Order
   migration account. Run mvn flyway:info and confirm V1–V5 succeeded and
   only V6__operator_pricing.sql is pending on order_db. Run mvn flyway:migrate
   flyway:validate and check history, item count and current commission.
   Do not rerun the seed or apply Order V6 to the Contributor database.
3. Deploy the updated Contributor JAR with CONTRIBUTOR_OPERATOR_ID and
   OPERATOR_TO_CONTRIBUTOR_KEY, then the Order JAR with ORDER_OPERATOR_ID
   and OPERATOR_TO_ORDER_KEY. Use the named audit identity and separate
   random base64url credentials of 43–128 characters, distinct from every
   existing internal key. Check each service's local readiness before moving on.
4. Install the combined infra/aws-five/operator.inc once. Run nginx -t and
   reload after validation. Verify public operator paths remain denied.
5. Deploy arsr-contributor once and then arsr-operator once with
   wrangler.management.jsonc. Keep OPERATOR_ORIGIN, Access secrets,
   MANAGEMENT_ENABLED and the manager key. Configure matching bank and Order
   keys as operator Worker runtime secrets only. Enable BANK_REVIEW_ENABLED
   and PRICING_ENABLED (literal true) after the dependencies are ready.
6. Verify MFA, denied public access, masked queue, item listing, active rate
   and history. Use disposable sandbox fixtures for write checks and inspect
   audit records. Check public prices and existing order snapshots. Never
   change a shared commission just to test connectivity.

Rollback by disabling the flags, restoring Worker versions, proxy and JARs
with their prior environments. Keep migration and audit history. Disabling
the UI does not revert prices or rates. Make any approved corrective changes
through a new audited decision.

## Phase 5.6 · Transaction monitoring and payment investigation

Purpose: let the authenticated sandbox operator inspect an order and diagnose
payment incidents without database console access. The two services retain
separate database ownership. The browser requests the order snapshot and
then the payment report for the selected order. These independent reads may
briefly disagree while an event is being delivered. Refresh both before
escalating. Never ask for another payment based solely on a missing record,
a timing hold or a transient mismatch.

Open /transactions from the operator overview. Search by receipt order UUIDv4,
contributor UUIDv4 or status. The browser does not persist filters or details.
The private binding forwards these GET routes from /api/v1/operator to
/internal/v1/operator on the relevant service. Use the existing response
envelope, no-store and X-Request-ID. No public contributor routes are added.

| Suffix | Service | Response |
|---|---|---|
| /transactions | Order | TRANSACTIONS_FETCHED with orders, page and hasNext |
| /payment-investigations/{orderId} | Payment | PAYMENT_INVESTIGATION_FETCHED with orderId, providerOrderId, status, amountInPaise, revision, timingHold, acceptedCaptures, ledgerCaptures, unexpectedCaptures, events and truncated |

Order accepts optional orderId, contributorId, status (ALL, CREATED,
PAYMENT_PENDING, SUCCESSFUL or EXPIRED) and page (1–99999). Results contain
up to 20 rows newest first, with contributor and order references, original
item, amounts, commission, applied revision, status and dates. Empty search
results return 200. Pagination uses an offset and may shift as new orders arrive.

Payment accepts no query. Returns up to 100 recent records ordered by recording
time, with counters across full history. Includes attempts, payment events,
webhook processing, ledger transactions and signed entries, outbox delivery
and timing holds. Webhooks match the stored providerOrderId. Events without
this association cannot be attributed. The payload lookup may scan the inbox;
monitor latency as volume grows. Event timestamps distinguish recording from
capture, processing, delivery or resolution. API instants use UTC. UI uses IST.
The values come from stored data and do not independently verify provider state.
No raw payloads, bank associations, contact details or free-text failures.
No replay, retry, refund, settlement or provider requests.

400 indicates invalid filters, 401/403 missing or wrong scope, 404 missing
payment record, 405 wrong method, 429 throttling, 502 invalid upstream response,
503 database failure. Preserve request IDs when escalating. One report is a
single database snapshot. The screen refreshes on demand.

### Rollout and rollback

1. Keep the existing MFA and exact email policy on the entire operator hostname.
   Preserve V6 Order and V9 Payment databases. No migration is needed.
2. Back up the current services, environment files, NGINX include and Worker
   versions. Use separate random base64url credentials (43–128 characters).
   Install INVESTIGATION_TO_ORDER_KEY only on Order and INVESTIGATION_TO_PAYMENT_KEY
   only on Payment. Each supports the usual _PREVIOUS rotation suffix.
   Deploy updated sandbox JARs, preserving provider, webhook and pricing settings.
   Check health and scoped access. Existing pricing and payment keys cannot
   access these routes.
3. Install infra/aws-five/operator.inc, validate nginx -t and reload.
   Deploy arsr-contributor with the updated private entrypoint, then arsr-operator
   using wrangler.management.jsonc. Keep MANAGEMENT_ENABLED and existing secrets.
   Add both matching investigation credentials as operator runtime secrets.
   Set INVESTIGATIONS_ENABLED=true last. Never put credentials in browser code.
4. Check denied unauthenticated access and public route isolation. Under MFA
   inspect a known successful sandbox receipt, then a held payment. Compare
   amount, capture and delivery evidence. Leave the held record unchanged.
5. Disable INVESTIGATIONS_ENABLED first to roll back. Revoke both credentials,
   restore prior artifacts and configuration as needed. No data rollback.

Run bash infra/aws-five/check-investigations.sh for disposable PostgreSQL
and HTTP tests. Run node infra/aws-five/check-transaction-ui.mjs for mocked
Chromium checks with the existing contributor Playwright dependency.
