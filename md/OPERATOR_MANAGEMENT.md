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
