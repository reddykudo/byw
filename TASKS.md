# Implementation tracker — V1 sandbox

## Sandbox baseline v0.5.6-sandbox | 2026-12-25

Operator-supplied deployment checks confirm Contributor V6, Order V6 and Payment V9, the combined contributor dashboard and phases 5.2 through 5.6. A ₹51.20 test checkout produced one accepted capture, one ledger capture and delivered success. The ₹45 entitlement is accounting evidence only. Earlier dated plans below are historical. See BLOCKERS.txt for remaining release work.

Local maintenance checks passed with 340 Maven tests, 28 Node tests, 48 Playwright tests, both Vite builds, three Worker dry-runs and infra/aws-five/check.py. Database integration and provider tests were not repeated for maintenance. Gitleaks flagged the phrase about encryption/HMAC keys in both SECURITY.md copies at line 48. Manual review found prose only. No broad exclusions added.

Status: sandbox work in progress; update only after evidence. Existing docs complete per user, but API amendments must be applied to migrations. Dependencies are ordered; independent tasks may run in parallel. Each task should be a small reviewable change.

## M00 — Repository and contract review
- [x] T001 Locate five original specs and API bundle; preserve originals; record conflicts and latest amendments.
- [ ] T002 Verify JDK/Maven/Node/Docker versions; choose compatible pinned versions.
- [x] T003 Scaffold three independent Maven services and frontend; package by feature.
- [x] T004 Add gitignore, env example, local compose skeleton and CI checks.

Gate: clean builds, no secrets, documented source map.

## M01 — Database and shared foundations
- [ ] T005 Bootstrap three DBs/users; test cross-DB denial.
- [ ] T006 Contributor Flyway C01–C05/C07 + Spring Session. Revised bank-account scope tracked under T018.
- [ ] T007 Order Flyway O01–O08 including payment_order_id, revision, event version/hash amendments.
- [ ] T008 Payment Flyway P01–P09 including snapshots/expiry/revision and retry operation/index amendments.
- [ ] T009 Verify constraints, audit triggers, immutable fields, indexes and Hibernate validate using Testcontainers.
- [x] T010 Implement response envelope, strict JSON, UUID validation, correlation, exception mapping per service.
- [ ] T011 Implement scoped internal auth, deadlines, rate limits and secret validation.
- [x] T012 Implement AES-GCM key ring, HMAC lookup/cursor and test vectors; no PII logs.

Gate: real PG migrations and common contract/security tests pass.

## M02 — Contributor
- [x] T013 Operator fixture/onboarding and category seeds, audit.
- [x] T014 CAPI01 public profile.
- [ ] T015 CAPI03/05/06 login/session/CSRF with lock and rotation.
- [ ] T016 CAPI04/07 logout/password and session revocation.
- [x] T017 CAPI08/09 profile read/edit and image storage.
- [x] T018 Revised CAPI19 sandbox eligibility and bank accounts. See [Contributor payment account amendment](md/CONTRIBUTOR_PAYMENT_ACCOUNT.md).

Gate: owner isolation, authentication and profile tests pass.

## M03 — Catalogue and pricing
- [x] T019 Seed global items and commission through audited operator workflow.
- [x] T020 OAPI01 catalogue.
- [x] T021 Payment fee estimate and overflow-safe fixed point tests.
- [x] T022 OAPI02 price preview with validated internal client.

Gate: exact paise arithmetic, no writes on preview, changed price cases tested.

## M04 — Order and payment creation
- [x] T023 Order request validation, consent encryption and snapshot calculation.
- [x] T024 Permanent idempotency reservation and atomic order creation.
- [x] T025 PaymentProvider boundary and fake adapter.
- [ ] T026 Payment aggregate creation and unique association, version-fenced claim.
- [ ] T027 Razorpay sandbox adapter create/fetch, validate provider responses; verify docs and sandbox behaviour.
- [x] T028 OAPI03 orchestration, association persistence and uncertain response recovery.

Gate: one aggregate per order, no network in tx, no blind provider recreation.

## M05 — Verified capture and events
- [x] T029 Checkout verification endpoint and signature tests.
- [x] T030 Raw webhook verification and durable inbox.
- [x] T031 Worker claim/lease/version fencing and provider evidence fetch.
- [ ] T032 Payment attempt state machine and accepted capture transaction.
- [ ] T033 Immutable financial ledger, unexpected capture and fee adjustment handling.
- [x] T034 Atomic payment revision/event/outbox and durable delivery worker.
- [x] T035 OAPI09 strict event DTOs and canonical fingerprint golden vectors.
- [x] T036 OAPI09 association/snapshot/revision validation and recovery outside tx.
- [x] T037 OAPI09 atomic state/job/audit/dedup commit, late success and rollback tests.

Gate: callback/webhook races, duplicate events and capture conflicts pass; no duplicate entitlement.

## M06 — Status, retry and recovery
- [x] T038 Payment aggregate status and exact retry operation status.
- [x] T039 OAPI04 read-only status/receipt and fail-closed checkout.
- [ ] T040 Payment atomic retry authorization and processing unique index.
- [x] T041 OAPI05 retry orchestration and same-key recovery.
- [x] T042 Expiry scheduler and unresolved payment reconciliation.
- [ ] T043 Stale idempotency/outbox/webhook recovery and operator escalation.

Gate: lost responses, expiry races, no successful regression, no unsafe retry.

## M07 — History and notifications
- [x] T044 OAPI07 cursor list and consent-first projection.
- [x] T045 OAPI08 own transaction detail.
- [x] T046 Payment batch financial summary and dashboard summary.
- [x] T047 CAPI16/17/18 enrichment and exact ID/owner checks.
- [x] T048 WhatsApp worker with fake adapter, consent, unique job, safe retry/UNKNOWN.

Gate: all consent combinations, no partial enrichment, signed ledger totals and notification dedup.

## M08 — Frontend
- [ ] T049 App shell, API client, accessible shared UI.
- [x] T050 Public contributor page, catalogue, preview and optional consent form.
- [x] T051 Order create, checkout adapter and callback verification.
- [ ] T052 Status polling, receipt, explicit retry and lost-response handling.
- [ ] T053 Contributor login, session/CSRF and forced password change.
- [x] T054 Dashboard, history/detail and profile editing.
- [ ] T055 Vitest/Playwright journeys and mobile/accessibility checks.

Gate: complete browser journey against sandbox/fake provider.

## M09 — Integration and release readiness
- [ ] T056 Nginx allowlist, private network, body/rate/deadline tests.
- [ ] T057 Metrics/logs/alerts and incident runbooks.
- [ ] T058 Concurrency/fault injection suite and history benchmark.
- [ ] T059 Generate OpenAPI/Postman from implemented contracts; compare API.md.
- [ ] T060 Docker builds, CI, backup/restore drill.
- [ ] T061 Opt-in Razorpay sandbox end-to-end test and evidence report.
- [ ] T062 Review all acceptance gates and unresolved blockers; no live deployment.

## Deferred — not sandbox implementation tasks
Production operator identity and bank verification operations, future manual transfer process, legal/RBI/provider approval, GST/TDS/invoice and fee variance policy; mandatory refund/chargeback operations; privacy retention/withdrawal/erasure; production key rotation/TLS, operational SLOs and alert delivery. No live money until resolved.

## Evidence template
Task ID | status (pending/in progress/blocked/done) | commit or changed files | commands and actual results | blockers | next action. Progress = completed tasks / 62; deferred items excluded. Do not count design documentation as implementation.

## Local evidence — 2026-12-15 (Apple Silicon, no Git metadata)
- T001 done. Read AGENTS, README, tracker and all 15 Markdown files in md/ (docs/ absent). REQUIREMENTS (CON, APR, CAT, ORD, PAY, NOT, NFR and deferred SET) and ARCHITECTURE (ARC01–12) restored by user and read in full after initial empty files. DECISIONS D01–24 and DATABASE §§1–11 define ownership and schema. md/API/API.md defines common protocol, CONTRIBUTOR_API, ORDER_API and PAYMENT_API define endpoints, RAZORPAY_API is provisional. INTER_SERVICE_API supplies schema amendments. PAYMENT_FLOW, SECURITY, FRONTEND, TESTING and DEPLOYMENT cover operations and acceptance.
- Use CAPI01 public fullName over C01, OAPI01 price/name/id over O01 creation-time sort, API01 X-Internal-API-Key over D08 examples and fixed 24h sessions over D07 open duration. Order owns WhatsApp per ARC06/O05/OAPI09 over D12. Duplicate association goes in safe metadata with data null. Use OAPI09 eventVersion, fingerprint and revisions over P07 draft payload.
- Integrate INTER_SERVICE_API into empty baselines once. O03 unique write-once aggregate and monotonic revision, O07 positive version and 32-byte hash, P01 immutable price split and expiry with independent revision, P08 RETRY_PAYMENT and unique processing retry override create-only. No backfill, C06 or settlement.
- T002 partial. java -version 21.0.13.1, mvn -v 3.10.3, psql --version 18.7. Local Boot parent and web starter 4.2.0 cached. node -v, npm -v, docker version and docker compose version unavailable. npm registry DNS failed. Recheck frontend and container pins when available.
- T003 partial. Existing services/{contributor_service,order_service,payment_processing} mapped to Contributor, Order, Payment. Independent Boot POMs, loopback YAML, UTC Clock and application tests. mvn -o -B -Dmaven.repo.local=<temporary copy of ~/.m2/repository> -f <service>/pom.xml verify passed in each (3 tests, 0 failed/errors/skipped). Default cache lock denied. frontend/src/app with React TS Vite and .nvmrc. python3 -m json.tool passed both JSON files. npm install, lockfile and build pending.
- T004 partial. .gitignore, .env.example, private database-only compose.yaml and .github/workflows/checks.yml. Ruby YAML parsed workflow, Compose and three service configs. Docker config and CI execution pending.
- T005 partial. infra/init/01-databases.sql and infra/check-isolation.sh provision and check six roles across three DBs, wired to private Compose and CI. sh -n and YAML parse passed. pg_isready no response, psql local socket denied, isolated initdb failed at shmget (Operation not permitted). No PostgreSQL tests executed.
- T001 follow-up. shasum -a 256 verified all 13 unchanged documents, re-baselined both restored files. API bundle overrides ARCHITECTURE §§7–9,11,13–16 sketches. Persist P01 before provider creation and P02 only for a verified provider payment ID. Acknowledge durable P04 inbox before worker processing. Use CAPI16–18 without partial results, allow inactive dashboard access, use API01 scoped header and per-job backoff. CON-11 settlement display remains deferred per §8 and sandbox scope. C04 fixed seeds supersede illustrative categories.
- T006–T008 partial. Service-local src/main/resources/db/migration SQL includes the 23 application tables, Spring Session, category seeds, audit triggers, O03/O07/P01/P08 amendments, immutable snapshots and capture guards. Flyway Maven plugin uses Boot-managed versions. CI runs flyway:migrate and flyway:validate per database, followed by infra/check-{contributor,order,payment}.sql. No automatic migration on service startup. Empty databases only.
- T009 pending. Temporary Python static check matched table sets, column counts, all amendment names exactly once, 16 distinct UUIDv4 seeds and retry index presence. This does not validate SQL execution. Offline flyway:info failed resolving uncached org.flywaydb:flyway-maven-plugin:12.11.0. Maven Central DNS unavailable. Real PostgreSQL, Testcontainers, Hibernate mappings/validation, concurrency and rollback checks remain open. Further work includes deferred ledger completeness and same-transaction entry checks, job transition/requeue enforcement, operator permissions and category assignment rules. No provider calls.
- Final scaffold check. mvn -o -B -Dmaven.repo.local=<temporary cache> -DargLine=-javaagent:<cached mockito-core-5.24.0.jar> -f <service>/pom.xml clean verify succeeded independently for all three services (3 passed, 0 failed, 0 skipped). All 15 restored source checksums passed. No Git repository detected by git status --short.

### M01 HTTP contracts — 2026-12-15
- T002/T004 follow-up. Docker CLI 29.10.1 and Compose 5.8.1 now installed. docker compose --env-file <temporary validation placeholders> config --quiet passed. Docker daemon socket denied, node and npm unavailable. The database and frontend gates remain open.
- T010 done (2/62). API01, ARCHITECTURE §§13–14, SECURITY validation and TESTING common HTTP. Each independent service has api/ApiInput, ApiResponse, ApiResponses, ApiExceptionHandler, RateLimitExceeded and RequestIdFilter with ApiContractTest and ApiHttpTest. Public request IDs are replaced by default. Enable app.trusted-ingress only when every inbound connection passes through a trusted proxy or authenticated service boundary. No new production route. T011 owns the actual limiter, service credentials and deadlines.
- Focused Order tests caught permissive Spring UUID binding and a missing Retry-After value. Custom UUID binding and a typed delay fixed both. mvn -Dtest=ApiHttpTest,ApiContractTest test passed 37/37. Repeated the offline clean verify command above for each service, 38/38 each including startup, total 114 passed, 0 errors, failures or skips. jar tf confirmed test controllers absent from all three JARs. shasum -a 256 -c verified all 15 specification files unchanged. No database or provider calls in these tests.

### Further sandbox work — 2026-12-15
- T011 partial. Added InternalAccess, CallerBudget, RequestDeadline and InternalAccessTest to the three api packages plus .env.example. API01/INTER_SERVICE_API caller matrix, deny missing credentials locally, require configured keys for sandbox, constant-time matching and shared rotation budget. Focused tests 15/15, then offline clean verify 129/129 using the same temporary cache and agent. Bucket4j unavailable in the cache and Maven Central DNS failed, so a synchronized token bucket currently supplies burst 25 and greedy 5/s. Revisit Bucket4j, endpoint-specific public limits and SQL/client deadlines as integrations land. Docker socket still denied. Node/npm still absent.
- T012 done. Contributor and Order privacy packages, .env.example. AES-256-GCM format 1 stores a byte format, big-endian four-byte key version, random 12-byte nonce, ciphertext and 16-byte tag. AAD covers format, version, original UUID and UTF-8 field name. Independent lookup and cursor keys, sandbox startup validation, constant-time cursor verification, no sensitive diagnostics. OpenSSL C and Python HMAC fixture comparisons, tamper, rotation, contact, owner and precision tests passed. Offline clean verify 139/139 then two additional PrivacyConfigurationTest cases passed. Consent projection remains T044.
- T021 done. Payment pricing/FeeCalculator and FeeController plus tests. PAYMENT_API fee estimate, PAYMENT_FLOW Pricing and DATABASE §1. Rates must be explicitly supplied in the documented 0–2000 bps range. Checked 17,010 combinations against exhaustive search, overflow, zero rates, strict input, scoped caller access and response fields. Focused tests 4/4 and 9/9. Offline clean verify 154 passed (49 Contributor, 49 Order, 56 Payment), no failures or skips.
- T019 partial. infra/sandbox/catalogue.sql requires explicit fixture prices, rate and reason, serializes initial activation and refuses an existing catalogue. T020 partial. Added sandbox JDBC profile and per-service pool settings, Order catalogue controller/repository, .env.example URLs and CI packaging check. CatalogueControllerTest 3/3 passed with mocked repository. Offline -Psandbox compile succeeded, -Psandbox -DskipTests package blocked by uncached spring-boot-starter-jdbc 4.2.0 and postgresql 42.7.14. Still need actual bootstrap, Operator grant, real PG checks and ingress limits.
- T022 partial. PricePreviewController, PricePreviewService and PaymentFeeClient with PricePreviewTest. OAPI02 and Payment fee estimate, 1 KiB limit, strict UUID, ten-second budget, independent read before network, exact numeric validation, mapped upstream errors and no retries. Eight focused MVC/client tests passed with simulated dependencies. Offline clean verify 165/165. End-to-end HTTP and real PG remain blocked.
- T014 partial. Contributor profile/PublicProfile, PublicProfileRepository, PublicProfileController, PublicProfileTest. CAPI01 public field allowlist, active-only SELECT, no contact columns, generic 404, UUID WebP paths and link validation. Focused mocked MVC 10/10 passed. Static image path /images/contributors/ awaits T017/T056. Real PG still needed.
- T018 partial. Contributor eligibility package provides the provisional Order-only lookup exclusively under sandbox, gated by active/nondeleted state and explicit fixture UUIDs. Missing allowlist denies all. Mixed production profiles and provider credentials in Contributor reject startup. Four focused negative tests passed. Positive PG lookup and image/credential fixtures remain pending. No C06 or real account verification.
- T023 domain validation passed 6/6 focused OrderPreparation tests covering OAPI03 and O03/O04, Unicode, independent consents, encryption, HALF_UP, overflow, expiry and price reconfirmation. HTTP headers, body limit and 409 metadata remain part of T028.
- T024 partial. OrderCreationRepository and OrderCreationIT implement T1 reservation and T3 revalidation, item and commission locks, atomic order/details/audit and reservation association. OAPI03 and DATABASE O02–O06. test-compile passed. CI runs the integration test explicitly with -Psandbox after migration and catalogue fixtures. Concurrent reservation and rollback tests have not executed locally.
- T025 done. PaymentProvider and test-only FakePaymentProvider. PaymentProviderTest 3/3 passed for ambiguous response, evidence isolation and no implied idempotency or fabricated attempt on create. The fake intentionally permits multiple orders per receipt to detect unsafe retry assumptions.
- Provider review. Razorpay docs https://razorpay.com/docs/api/orders/create/ and https://razorpay.com/docs/api/orders/fetch-with-id/ specify order receipt and uniqueness. No assumption of create replay. https://razorpay.com/docs/api/payments/fetch-with-id/ and https://razorpay.com/docs/api/orders/fetch-payments/ examples show created_at, which cannot establish capturedAt. Use no invented timestamp. Signature references https://razorpay.com/docs/payments/payment-gateway/web-integration/standard/integration-steps/ and https://razorpay.com/docs/webhooks/validate-test/. No provider API called.
- T026 partial. Payment creation package includes P01/P08 creation, atomic initial claim and P03 history, version-fenced finalization and UNKNOWN scheduling. Separate sandbox + razorpay-test profiles required. Four focused orchestration tests passed with mocks (claim order, wrong key, deadline, credential rejection, ambiguous response and mismatch). Real concurrency, duplicate metadata and recovery still open.
- T027 partial. Payment provider/razorpay/RazorpayTestAdapter with fixed HTTPS host, no redirects or automatic create replay, strict evidence checks, no invented capture time. 11/11 mocked adapter tests passed. LocalCredentialsIT 1/1 verified Payment-only local credential loading and Basic header against a mocked client. The file is excluded from Git and Docker, mode 0600, outside classpath. No real credentials in source. Host resolution for api.razorpay.com failed. No actual Razorpay requests made, credentials and provider behaviour unverified remotely. An independent webhook secret is still required for webhook intake.
- T028 partial. Order creation controller, clients, service, finalization repository, and four passing orchestration tests using mocks. Both sandbox and razorpay-test profiles required. Initial checkout only accepts a matching INR amount and a test key. Confirmed duplicate suppression, price reduction, timeout without replay, and suppression of checkout on reported concurrent success. Real PG finalization races, cross-service HTTP, status recovery and end-to-end payment still unverified.
- T029/T030 partial. RazorpaySignatures and tests passed 3/3 independent HMAC cases covering stored provider order ID, exact raw bytes and independent webhook secret. No callback or webhook success endpoint until durable verification and capture are implemented.
- Explicit opt-in RazorpayAuthenticationIT uses documented GET /v1/orders?count=1 (https://razorpay.com/docs/api/orders/fetch-all/) and discards the body. mvn -Dtest=RazorpayAuthenticationIT -Drazorpay.test.auth=true test failed to connect, no HTTP status or remote credential verdict. Local mocked authentication passed separately.
- T030 route rationale. PAYMENT_API proposed POST /api/v1/webhooks/razorpay accepts provider notifications independently of browser callbacks. Sandbox + razorpay-test only. P04 normalized fields follow https://razorpay.com/docs/webhooks/payments/. No new schema. Acknowledgement covers durable receipt, never payment success.
- WebhookReceiver, WebhookController and WebhookInbox now verify raw bytes, enforce 256 KiB, retain only allowlisted evidence and acknowledge supported events after commit. Four focused tests passed. PaymentCreationIT and WebhookInboxIT added to CI for real PostgreSQL fencing and concurrent duplicate delivery. Not run locally. Webhook intake still requires separate secret and a worker before end-to-end use.
- T035 done. Order events/PaymentEvent and PaymentEventCodec implement OAPI09 version-one typed validation and SHA-256 over compact UTF-8 using declared contract field order with lowercase UUIDs and normalized UTC instants. Two tests passed including independent Python hashlib golden vectors for success and failure, missing flags, malformed fields, duplicate keys, conflicting values and overflow.
- T023 done. Additional OrderCreationControllerTest coverage passed 3/3 including mandatory canonical UUIDv4 key, duplicate headers, query rejection, 4096-byte cap, invalid pricing, duplicate association metadata and PRICE_CHANGED preview. T028 integration and SQL checks remain outstanding.
- 2026-12-15 checkpoint 7/62 done. Offline clean verify with temporary Maven cache and Mockito agent passed 219 tests (Contributor 63, Order 75, Payment 81), zero failures/errors/skips in regular suites. LocalCredentialsIT passed separately. RazorpayAuthenticationIT attempted once and failed before HTTP response due to network access. No payment created. YAML parse and docker compose config --quiet passed, 15 specification checksums unchanged. Private configuration mode 0600, ignored per temporary Git index, key material absent from other workspace files, build logs and packaged application classes. Working directory still lacks Git metadata. See services/payment_processing/SANDBOX.md. No frontend build, real DB suite, checkout verification, accepted capture or end-to-end sandbox claim.

### T031 webhook worker — 2026-12-15
- Partial. DATABASE P04, PAYMENT_FLOW recovery jobs and PAYMENT_API webhook contract. Payment webhook/WebhookJobs claims a due row with SKIP LOCKED and a 60-second lease, recovers stale claims and caps automatic attempts at six. WebhookWorker fetches payment and order after the claim connection closes. WebhookEvidenceHandler defines the transaction boundary for T032. The event and aggregate are locked before applying evidence, with a final lease/version check and rollback on stale completion. Missing handlers leave the queue untouched. No provider requests made.
- Offline Maven using the temporary cache and Mockito agent above. -Dtest=WebhookWorkerTest test passed 8/8. Payment clean verify passed 89/89, no failures, errors or skips in the regular suite. WebhookJobsIT compiled and is wired into .github/workflows/checks.yml before WebhookInboxIT. Ruby YAML parse passed. All 15 specification checksums matched.
- -Psandbox -Dtest=WebhookJobsIT test failed before execution because spring-boot-starter-jdbc 4.2.0 and postgresql 42.7.14 are uncached. Maven Central and api.razorpay.com DNS unavailable, Docker socket denied and pg_isready returned no response. Keep T031 open until PostgreSQL concurrency, rollback and retry checks run and the T032 handler is wired. Git status unavailable because this workspace has no Git metadata.

### T032 payment attempt handling — 2026-12-15
- Partial. Payment attempt/AttemptTransition, PaymentAttemptService, AttemptRepository and CaptureRepository implement DATABASE P01–P03 and the required capture effects in P05–P07, PAYMENT_FLOW provider verification and OAPI09 payloads. Wired WebhookEvidenceHandler into the sandbox worker. Evidence and aggregate checks precede writes. Verified acceptance, PAID, revision, history, the five capture entries, outbox and webhook completion share one transaction. Unchanged evidence has no effects. Extra or mismatched captures record only actual customer payment in its original currency and require investigation.
- PaymentProvider evidence can carry an independently verified failure time. No Razorpay timestamp mapping was invented. Without a verified capture or failure time the handler rolls back and the worker schedules bounded retry with MISSING_EVENT_TIME. Failure events conservatively use definitiveFailure=false pending complete provider discovery. T033 ledger enforcement/adjustments and T034 delivery remain open.
- Offline Maven with the earlier temporary cache and Mockito agent. Focused -Dtest=PaymentAttemptServiceTest,AttemptTransitionTest,WebhookWorkerTest test initially passed 20/20. Added three more regression cases for precision, provider association and late authorization. Final Payment clean verify passed 104/104 regular tests with no failures or skips. YAML parse and all 15 original specification checksums passed.
- PaymentAttemptIT compiled and added to .github/workflows/checks.yml for competing captures, redelivery and rollback on outbox conflict. Offline -Psandbox -Dtest=PaymentAttemptIT test failed before execution due to missing spring-boot-starter-jdbc 4.2.0 and postgresql 42.7.14. Maven Central DNS unavailable, Docker socket denied, pg_isready no response. Keep T032 unchecked pending real PostgreSQL evidence and provider timestamp verification. No provider traffic, live credentials or settlement work. Workspace still has no Git metadata.

### T033 — ledger controls and actual gateway charges
- DATABASE P05/P06 and PAYMENT_FLOW provider verification require immutable capture sets, exact order/attempt linkage and signed actual fee changes. V5 adds enforcement triggers only, preserving the approved tables, columns and indexes. New capture keys use the existing CAPTURE / UNEXPECTED_CAPTURE convention. Actual charges are recorded in payment currency. Refund and chargeback allocation policies remain deferred.
- Razorpay payment entity https://razorpay.com/docs/api/payments/entity/ describes fee including GST and tax as GST. For captured INR evidence use fee minus tax for the net gateway fee when both are known. Missing tax leaves the net fee unknown. Foreign currency charging semantics remain unverified, so keep foreign capture amounts without inferring fees.
- Added signed charge changes, attempt-version checks for stale webhook observations and V5 deferred ledger validation. PaymentAttemptIT now covers repeated corrections, unknown versus zero, sealed headers, empty adjustments and attempted extra earnings.
- Offline Maven focused PaymentAttemptServiceTest, WebhookWorkerTest, FeeAdjustmentTest and RazorpayTestAdapterTest passed 39/39. Offline clean verify passed Contributor 63, Order 75 and Payment 115 with zero skips. Packaged V5 matched source and shasum verified all 15 specifications.
- T033 remains open. PaymentAttemptIT compiled but offline -Psandbox -Dtest=PaymentAttemptIT test stopped before execution because spring-boot-starter-jdbc 4.2.0 and postgresql 42.7.14 were unavailable. pg_isready reported no response. V5 and ledger integration still need real PostgreSQL verification. T032 provider timestamp gap remains. No Razorpay traffic.

### Contributor service review, 2026-12-16

- T057 partial, D15 and DETAILED_PROJECT_DOCS/api/contributor/CAPI16–18. History uses OrderHistory and PaymentHistory interfaces. Sandbox eligibility checks the fixture allowlist around ActiveContributors lookups. No public route or database schema changes.
- Contributor emits structured JSON request logs with requestId, route template, status and durationMs. Layer completions use INFO and starts use DEBUG. See the contributor logging follow-up. The contributor.operation timer counts and times intercepted calls by layer, operation and outcome (returned or exception). Use http.server.requests for final HTTP outcomes. Repository timings include connection acquisition and mapping. They do not measure individual SQL statements.
- Actuator health probes and metrics are on loopback only, default port 9081 (CONTRIBUTOR_MANAGEMENT_PORT). Keep management off ingress. CAPI18 mentions 17 planned metrics without specifying the inventory. Exact coverage, alerts and incident runbooks remain open.
- Evidence in services/contributor_service: mvn -B -Psandbox clean test passed 91 tests. Flyway migrate and validate passed on isolated PostgreSQL. mvn -B -Psandbox -Dtest=ContributorSandboxIT test passed separately with an empty eligibility allowlist. Missing public profile returned 404, metrics recorded controller/service/repository calls, and only the management listener served the meter. Local Compose environment rejected an invalid allowlist UUID, and host PostgreSQL on 5432 lacked contributor_runtime. No local credentials or database roles changed on that server.

### Contributor clean architecture follow-up

- The 91 tests and PostgreSQL check above describe the intermediate revision only. After the user deferred testing, the final revision passed compilation of main and test sources with `mvn -B -o -Psandbox -DskipTests clean test-compile` in services/contributor_service. Runtime and regression verification remain pending.
- Kept feature packages per T003. Within auth, profile, eligibility and history, use case services own the rules and depend on application interfaces. Spring configuration wires implementations. Services have no imports from Spring, servlet APIs or the HTTP API package. Application exceptions and deadlines are mapped at the HTTP boundary.
- CAPI03–09, CAPI16–18 and the sandbox-only eligibility path retain their route definitions. Session, CSRF, password hashing, multipart parsing, JDBC, image storage, transaction synchronization and external HTTP calls live in adapters. CAPI09 omitted and null fields retain the existing distinction. Cleanup of newly stored pictures runs on confirmed rollback. Old picture retention remains unresolved.
- Next verification should cover sandbox bean wiring and telemetry, failed login counter commits, session expiry and revocation, password change, profile rollback and Order/Payment envelope compatibility. No production eligibility or schema change.

### Contributor package and dependency refactor

- Follow-up to T003 and T057. See services/contributor_service/ARCHITECTURE.md for the feature packages, application interfaces and adapter responsibilities. CAPI03 and CAPI07 govern login and password policy, CAPI01 and CAPI08–09 govern profiles, CAPI16–18 govern history. Sandbox eligibility remains provisional.
- Moved login failure decisions from SQL to LoginPolicy using the injected clock and the locked credential's attempt count. Preserved the five-attempt cap, 15-minute lock and denial after transaction completion. Persistence handles HMAC and AES operations. ContributorEvents limits log data at the application boundary.
- Compilation evidence for this revision only. From services/contributor_service, sh scripts/compile-core.sh compiled domain then application with java.base alone. mvn -B -o -Psandbox -DskipTests clean test-compile succeeded for 68 main and 18 test sources. Runtime testing remains deferred by request, including real PostgreSQL lockout concurrency, Spring wiring, request metrics and history transport behavior.

### Contributor logging follow-up

- T057 partial. ContributorObservability emits DEBUG starts and failure types plus INFO completions. Added events for domain validation, HTTP boundaries, internal access, CSRF checks, transaction completion, privacy operations, storage cleanup and upstream responses. Contributor sandbox defaults to DEBUG, other profiles to INFO via CONTRIBUTOR_LOG_LEVEL. See services/contributor_service/ARCHITECTURE.md.
- sh scripts/compile-core.sh and mvn -B -o -Psandbox -DskipTests clean test-compile succeeded in services/contributor_service (68 main and 18 test sources). Runtime log capture, redaction checks and volume measurements remain deferred with the test suite.

- T057 contributor follow-up. Explicit DEBUG and INFO calls now appear in all five controllers and five repositories. All six services emit typed policy events. Core and Maven compilation passed with tests skipped. javap confirmed the login DEBUG and INFO calls in the compiled controller. No runtime log capture or deployment performed.

- T057 structured logging. The contributor source scan found 247 SLF4J emission sites with layer, operation and step fields. No plain logger.debug/info/warn/error/trace calls remained. Service checkpoints use typed events. sh scripts/compile-core.sh and mvn -B -o -Psandbox -DskipTests clean test-compile passed. Runtime logging verification and load measurements remain deferred.

### Manual contributor sandbox checks — 2026-12-16

- Seeded one active dummyuser directly in the isolated contributor_db on loopback port 56482 using a single transaction for contributor, profile, credentials and website. Confirmed four operator audit inserts, contact encryption round trips, lookup hashes and Argon2 verification. The picture is a local 1×1 WebP placeholder. No live provider or shared database was used.
- Flyway validated four migrations. Frontend npm run build passed. CAPI01 through the local frontend proxy returned 200 with six public fields, no-store, nosniff and matching request ID. Unknown name returned 404, short name and unexpected query returned 400. The existing React app has no public profile route.
- Initial Chromium sign-in returned 503 because the PostgreSQL audit trigger rejected missing actor context. Added transaction-local actor and request settings via AuditContextRepository for system login writes and authenticated contributor changes. Added a real PostgreSQL integration check for actor selection and context cleanup. sh scripts/compile-core.sh and mvn -B -Psandbox -Dtest='*Test,ContributorSandboxIT' clean package passed (93 tests, zero failed, errored or skipped).
- Retested the built React UI in Chromium. CAPI05 and CAPI06 returned 200, a Secure HttpOnly session cookie was present, CAPI03 returned LOGIN_SUCCESSFUL with a committed transaction, and the refreshed CSRF request succeeded. The login request emitted 69 correlated events across ten layers. A scan of the service log found no fixture username, phone, test password or Argon2 prefix.
- The automatic dashboard request returned 502 after an upstream transport failure. T046 is open. Payment has an internal access rule for financial-summary but no matching controller was found. Additional manual UI flows remain pending.

### Order catalogue and preview | 2026-12-17

- T020 and T022 partial. Feature-first catalogue separation, structured JSON logging, and up to two retries for transient read-only fee estimate failures. This supersedes the earlier no-retry note for estimates. No order creation retry added.
- Order clean verify passed 79 tests. Flyway migrate and validate succeeded on disposable PostgreSQL. Sandbox package passed 3 tests across CatalogueRepositoryIT and OrderCreationIT. A packaged sandbox GET returned Coffee, Tea, Dosa in order with inactive and deleted rows excluded. Checked 13 correlated log events with no item names or IDs. Local run supplied ORDER_AES_VERSION=1 to match the existing sandbox key version.
- Open contract difference. OAPI01 lists INTERNAL_SERVER_ERROR and RATE_LIMIT_EXCEEDED. Existing shared Order mappings use INTERNAL_ERROR and RATE_LIMITED. Preserved shared mappings pending reconciliation. Nginx limits and live Order-to-Payment integration remain unverified.

### Order creation and event boundaries | 2026-12-17

- T024/T028 partial. Separated OAPI03 request and checkout rules, application orchestration, JDBC, HTTP, web and sandbox wiring. Domain and application compile using only Java 21 java.base. Added this dependency check to the backend workflow. T035 codec and evidence validation separated. Existing success and failure canonical hash vectors still pass.
- Order offline clean verify passed 87 tests. Fresh PostgreSQL Flyway migration and validation succeeded. Sandbox clean package passed four integration tests, including an UNKNOWN payment association, conflicting association rollback and subsequent completion with the original association.
- Loopback smoke test used the packaged Payment fee endpoint, disposable Order PostgreSQL and deterministic Contributor eligibility stub. Verified 200 PRICE_PREVIEW_FETCHED, 409 PRICE_CHANGED and 409 IDEMPOTENCY_KEY_ALREADY_USED. The price conflict trace covered six layers and excluded test names, item ID, idempotency key and scoped client keys. No external provider call. This does not verify provider creation or automatic recovery.
- T036/T037 event processing, T039 status, retry, transaction history and T056 Nginx remain separate tasks. No Nginx configuration was present to test public limits. OAPI01 error-code difference remains open.

### T050 public contributor page | 2026-12-17

- Implemented /c/:username in frontend/src/features/appreciation with parallel public profile and catalogue reads, single-item selection, cancellable fee preview and optional details with separate consents. Vite forwards the public API requests to local Contributor and Order services. Set CONTRIBUTOR_IMAGE_DIR to the sandbox WebP directory for local pictures.
- npm run build passed. Local Playwright checks passed for dummyuser, missing profile, anonymous browsing without session/CSRF calls, catalogue outage and retry, both fixture items, ₹102.42 Tea preview, WhatsApp phone validation, 320px width and contributor login navigation. Used actual sandbox services with a simulated catalogue outage. The one-pixel fixture uses initials.
- T051 remains open. Proceed stays disabled pending backend eligibility and checkout integration. No details are submitted or persisted by the page.

### Contributor payment account amendment | 2026-12-17

- T018 revised and completed for sandbox. The explicit company-first collection requirement supersedes earlier C06/CAPI19 deferral, allowlist and operator-only submission notes. Contributors submit their own bank details. Verification, activation and replacement approval remain operator-controlled. See [the amendment](md/CONTRIBUTOR_PAYMENT_ACCOUNT.md). Original specifications preserved.
- V5 adds encrypted bank destinations, single-active uniqueness, restricted runtime grants, history protection and state-only audit. The private interceptor gained a separate, optional operator scope because the baseline only supported manual DB operators. Eligibility now reads authoritative records by ID or username. No provider operation or settlement code.
- Fresh disposable PostgreSQL applied and validated all five migrations. Runtime privilege checks, scripts/compile-core.sh and offline Maven sandbox clean verify passed. 105 tests passed, 0 skipped, including 10 account integration tests and 2 sandbox regression tests. A forced constraint failure initially exposed masked fields in PostgreSQL error detail. A scoped runtime logging change removed that detail. Final application and database log checks passed.
- Existing deployments need V5, the documented PostgreSQL role settings, sandbox operator credentials and a restart. Downstream work remains for Order and Payment to decode the new eligibility response, freeze the logical paymentAccountId and revalidate new attempts while preserving capture reconciliation. The prior Order decoder still expects SANDBOX_ELIGIBILITY_FETCHED. No changes to those services in this task.

## Order sandbox update, 2026-12-17

- T024/T028 remain partial. The revised Contributor payment account contract supersedes the sandbox eligibility response. V4 preserves legacy orders and requires an immutable payment account reference for new orders. Payment still needs to accept and persist paymentAccountId. Retry authorization and uncertain response recovery remain open.
- T044/T045 implemented in Order. Scoped history list and detail enforce ownership, successful status and consent. Payment enrichment remains a downstream dependency.
- Order verification used a disposable PostgreSQL database. Maven offline clean verify passed 98 tests. The sandbox package run with OrderCreationIT, CatalogueRepositoryIT and HistoryRepositoryIT passed 6 tests. No failures, errors or skips. Flyway V1–V4 validation, infra/check-order.sql and the restricted Java 21 core compile passed. HTTP checks covered private history access, missing detail, metrics and rejection of an ineligible contributor. Payment creation used a stub.


## Order lifecycle sandbox verification, 2026-12-17

This entry supersedes earlier partial Order implementation notes. Checked items cover the Order side against the documented contracts. Payment provider behaviour and cross-service release are separate gates.

- T020/T022/T024/T028 implemented for Order. Catalogue, pricing, permanent reservation, encrypted details, committed account binding, creation and recovery use OAPI01–03 and the contributor payment account amendment. PostgreSQL microsecond timestamp precision keeps expiry comparisons stable.
- T036/T037 implemented. OAPI09 enforces scoped access, canonical deduplication, snapshot and revision checks, late success, audit and one consented job in the same transaction. Failure injection verified rollback.
- T039/T041/T042 implemented. OAPI04 and OAPI05 use original-account eligibility, public projections, local receipts, explicit retries and exact-operation recovery. The expiry job defers unresolved payments. The bounded in-process budget follows the existing service approach without adding the proposed Bucket4j dependency.
- T043 remains shared. Order recovers reservations using version checks and logs escalation signals. Payment outbox/webhook recovery and external operator alert delivery are separate. T046/T047 financial summaries belong to Payment and Contributor per DETAILED_PROJECT_DOCS/api/payment/08_FINANCIAL_SUMMARIES.md. T048 notification delivery remains separate from atomic enqueue.
- V5__order_recovery.sql adds processing retry uniqueness and recovery scan indexes. Flyway migrated and validated V1–V5 on a disposable PostgreSQL cluster. infra/check-order.sql passed as order_migration. History test identifiers now vary across runs to avoid fixture collisions.
- Verification passed with Java 21 java.base-only core compilation, Maven offline clean verify (103 tests) and the sandbox clean package PostgreSQL suite (23 tests). Zero failures, errors or skips in the final runs. Packaged loopback checks returned health UP, missing order 404, unauthenticated payment event 401 and lifecycle metrics 200. Both scheduler scans ran.
- OrderFlowIT used HTTP fixtures for Contributor and Payment. Real Payment still needs aggregate status, retry authorization, exact retry lookup and event delivery. No live provider or settlement operation was run.

## Payment account integration — 17 December 2026

- T026 partial. The approved paymentAccountId amendment in md/CONTRIBUTOR_PAYMENT_ACCOUNT.md supersedes the original create example that omitted this required UUIDv4. Payment V6 and the existing internal create endpoint now preserve the immutable account supplied by Order. Duplicate requests cannot replace it. Historical nulls remain reconcilable.
- Offline Maven clean verify passed 121 Payment tests. The sandbox integration run passed 11 with one opt-in Razorpay authentication test skipped. Flyway validated V6, the V5 upgrade retained a legacy row, missing references failed on insert and infra/check-payment.sql passed as payment_runtime. Contributor sandbox clean verify passed 105 tests on isolated PostgreSQL. No external payment calls.
- End-to-end provider verification, status recovery, retry authorization and lookup, and event delivery remain open.

## Razorpay Test Mode verification — 17 December 2026

- LocalCredentialsIT and RazorpayAuthenticationIT passed, including HTTP 200 from the read-only orders API. This completes the previously skipped authentication check.
- RazorpayOrderIT passed with a disposable V6 database. Payment created one unpaid INR 102.42 test order, retrieved matching provider evidence and an empty payment list, rejected a changed account with 409 and preserved the original account and one creation attempt. The test is opt-in because each execution creates a Test Mode order.
- Provider checkout, payment capture and webhook delivery remain unverified.

## Sandbox checkout, discovery and Order delivery — 17 December 2026

- T029–T031 and T038 implemented in sandbox. Public verification requires a signed association, stored Order reference, independent provider evidence and an accepted capture. The webhook worker and discovery path share the ledger transaction. Status and exact retry lookup are scoped to Order. The public verify route and ingress requirements follow DETAILED_PROJECT_DOCS/api/payment/05_PUBLIC_CHECKOUT_VERIFICATION_PROPOSED.md and services/payment_processing/SANDBOX.md.
- T034 implemented with fenced claims, immutable redelivery and acknowledgement validation. A wrong acknowledgement retried the same event in PaymentFlowIT. OrderPaymentIT ran the real Order and Payment HTTP services on separate migrated databases with Contributor and provider fixtures. No receipt before delivery, then a successful INR 102.42 receipt.
- V7__payment_recovery.sql adds discovery scheduling, revision markers, timing holds and outbox indexes. Discovery resolves an ambiguous creation only after a unique matching receipt. No blind create. T032/T033/T040 remain provider-gated. The user selected pending when authoritative capture or failure time is absent. Do not substitute creation or observation time. Real provider reuse remains disabled by default. Checkout must stay private until timing, ingress and sandbox testing are resolved.
- T051/T052 implemented for local sandbox testing. VITE_SANDBOX_CHECKOUT=true enables order creation, hosted test checkout, callback verification, status polling and explicit retry. The Worker allows only verification and signed webhook POSTs to the future PAYMENT binding. No public tunnel was configured. Reload recovery needs the order ID. A lost create body cannot be reconstructed from a key alone.
- Final offline checks on disposable PostgreSQL passed Flyway migration and validation, 122 Payment unit/contract tests, 15 Payment integration tests, 23 Order integration tests and one separately enabled OrderPaymentIT. Three opt-ins were skipped in the general integration run (OrderPaymentIT ran separately, provider authentication and unpaid provider creation passed earlier and were not repeated). Both frontend builds and 11 Worker tests passed. A local Chromium check with simulated APIs, checkout script and receipt verified finalization and reload. No provider-backed paid checkout, external webhook delivery or live money movement was tested.

## Contributor financial summaries — 17 December 2026

- T046 and T047 implemented for sandbox. See DETAILED_PROJECT_DOCS/api/payment/08_FINANCIAL_SUMMARIES.md, CAPI16–18 and services/payment_processing/SANDBOX.md. V8__financial_summary_index.sql supports the two grouped ledger reads. No new public APIs or shared database access.
- The previous Contributor projection required adjusted gross to equal the original appreciation. Signed adjustments in the Payment contract can change gross. Preserve the original Order snapshot separately and check exact ownership, ID sets, currency and overflow-safe gross = commission + entitlement. Apply adjustments to the original capture cohort pending live accounting confirmation.
- Flyway applied and validated V1–V8. Offline Payment clean verify passed 122 tests. Sandbox integration passed 19 with three opt-in tests skipped in the general run. OrderPaymentIT passed separately using fixture provider evidence. Contributor sandbox clean verify passed 109 tests including FinancialHistoryIT against actual loopback Order and Payment jars. Verified owner totals, list and detail, anonymous projection, missing session, another owner's empty dashboard and generic detail 404. The first loopback attempt exposed missing Order privacy configuration in the test harness. The corrected isolated run passed. No live payment or deployment.

- T057 partial, Payment. Added framework-independent creation, retry and summary boundaries, a java.base compile check, structured layer logs, loopback Actuator metrics and webhook/outbox gauges. Capture ledger source now reflects checkout, reconciliation or webhook evidence. Local verification used bash scripts/check-core.sh, offline Maven clean verify (123 passed), isolated PostgreSQL sandbox integration (19 passed, 3 opt-in skipped), separate OrderPaymentIT (1 passed with simulated provider) and Order regressions (23 passed). The two external Razorpay checks remain unrun. Alert routing and incident runbooks remain open. See services/payment_processing/SANDBOX.md.

## Payment recovery and local incident checks

- T032/T033/T040 sandbox follow-up to the payment state and financial acceptance contract. V9__payment_event_time_holds.sql prevents a verified failure from clearing another attempt's timing hold. Retained unidentified V7 holds for review. Failure events include unresolved holds. Retry requires the exact failed payment IDs and rechecks state under lock. The Razorpay adapter still lacks verified capture and failure times. Keep pending when absent and keep provider reuse disabled.
- RecoveryService now compiles with java.base. DiscoveryRepository handles locking and the shared PaymentEvidenceWriter joins the existing transaction for webhook and discovery writes. Added the core compilation check to CI. T057 local triage instructions and read-only scripts/incident-check.sql are in services/payment_processing. External alert delivery remains open.
- Verified on fresh disposable PostgreSQL with V1–V9 migration and validation, infra/check-payment.sql and the incident scan before and after test fixtures. Offline Maven clean verify passed 123 Payment tests. Sandbox integration passed 22 of 25 with three opt-ins skipped. OrderPaymentIT passed separately with a simulated provider and 23 Order regressions passed. Two external Razorpay tests were not run. PaymentFlowIT now isolates caller budgets per scenario after the expanded suite hit HTTP 429. Production rate limits are unchanged.

- Payment sandbox follow-up, T027/T032/T057. RazorpayAuthenticationIT and RazorpayOrderIT passed in Test Mode using a fresh V9 database. One unpaid test order was created and fetched with an empty payment list. No external checkout, capture or webhook delivery was tested. Provider creation timestamps remain insufficient for terminal evidence. Offline RazorpayTestAdapterTest, WebhookReceiverTest and WebhookWorkerTest passed 32 tests. Local-only monitoring selected. Verified scripts/check-alerts.sh returns 0 for a clean database, 1 for a failed webhook fixture and 2 for an unavailable database. No external alert routing.

## Payment event time amendment

- T032/T033/T040 follow-up. Signed terminal events may lead inbox receipt by PAYMENT_WEBHOOK_CLOCK_SKEW_SECONDS (default 2, range 0–30). This replaces strict receipt ordering while preserving processing-time and order creation checks. The 63.725 ms capture regression and configurable failure boundary passed. Offline sandbox clean verify passed 130 tests with zero skipped. AWS rollout and recovery of the held transaction remain unverified.

- T032/T033/T040. User approved option B for Payment. When the provider API omits terminal time, a signature-verified payment.captured or payment.failed envelope can supply the business timestamp after matching the payment and order through the API. This supersedes the exact-time-only hold for these confirmed events. The event time is distinct from the exact banking transition. See services/payment_processing/SANDBOX.md for source attribution, reporting implications and remaining holds. Original specs preserved.
- Payment records eventCreatedAtSeconds in the sanitized inbox and timeSource in existing payment_events JSON. Complete discovery and explicit retry can reuse a verified persisted failure time only for the same failed payment IDs. No migration or public API change.
- Java core compile and Flyway V1–V9 validation passed. Offline Maven verify passed 127 tests. Disposable PostgreSQL integration passed 23 with three opt-ins skipped. OrderPaymentIT passed separately and 23 Order regression tests passed. Local signed fixtures cover capture, failure and retry with untimed API responses. External Razorpay webhook delivery remains untested.

- Hosted Test Mode checkout reached Razorpay through the BYW frontend and actual Order and Payment services, disposable PostgreSQL and a fixture Contributor eligibility endpoint. One simulated INR 102.42 payment reached CAPTURED through the demo bank. Callback returned HTTP 202. The database showed one creation attempt, one unresolved timing hold, zero inbox, ledger and outbox rows, and PAYMENT_PENDING in Order. External delivery and final receipt remain unverified. Added infra/sandbox/razorpay-relay.mjs for temporary, path-restricted local ingress. Public route checks returned 404 for root, 400 for unsigned POST and 503 with the webhook secret absent.

### T048 — 2026-12-22 WhatsApp acknowledgement

Implemented locally against BYW 795a15c. O05 and OAPI09 remain authoritative. Order owns the worker. OPEN-09 remains open for business approval of the provider and template. Meta Cloud API is an optional sandbox adapter. No real message was sent.

- Java 21 core-only javac boundary check including whatsapp/application passed. Updated CI to include it.
- From services/order_service, mvn -o -B verify passed 109 tests, zero failures/errors/skips. Includes sender fixtures, local HTTP request and response checks, policy and sandbox opt-in.
- Disposable PostgreSQL 18.7 with migrations V1–V5 and CI catalogue. mvn -o -B -Psandbox -Dtest=OrderCreationIT,CatalogueRepositoryIT,HistoryRepositoryIT,LifecycleIT,OrderFlowIT test passed 27 tests, zero failures/errors/skips. Concurrent claims, committed lease, stale writer fencing, no resend after expiry, retry consent withdrawal and invalid phone ciphertext verified. Integration log scan found neither the fixture phone nor provider ID. Database stopped.
- External delivery, provider approval, Meta test credentials and private egress remain unverified. See services/order_service/ARCHITECTURE.md.

### Phase 1 | 2026-12-22 | verified locally

- Contributor dependencies now compile under plain Maven. The default Spring profile excludes JDBC auto-configuration. Sandbox retains PostgreSQL. CI starts only the disposable database, packages Order and clones the empty migrated payment database before outbox tests. No production schema changes.
- The existing profile picture URL needs a read endpoint because the edge has no shared upload volume. GET /images/contributors/{uuid-v4}.webp returns no-store WebP for the current active, non-deleted profile only. Invalid, stale, inaccessible by policy and missing keys return 404. No directory listing or generic file route.
- The Contributor Worker forwards allowlisted requests before SPA fallback. The five-node sandbox uses one ayw.arsr.shop gateway, scoped Meta and Razorpay egress and a trusted edge address. Retry requests still require an empty body and reject payloads over 1 KiB with 413.
- Local Maven clean verify passed 96 Contributor, 109 Order and 127 Payment tests. PostgreSQL 18 passed migration validation (5, 5, 9), isolation and SQL checks plus 13 Contributor, 27 Order, 22 Payment and one combined HTTP checkout test. The combined test uses a provider fixture and verifies trusted request IDs and separate client rate budgets.
- Contributor frontend npm ci, lint, build, four gateway tests, twelve Playwright tests, Wrangler dry run and local route checks passed. Template checks, cfn-lint, cloudflared ingress validation and loopback NGINX checks passed. NGINX syntax used local listener and certificate substitutions. No deployed TLS or external provider tests.
- AWS and tunnel deployed manually. Meta approval and credential rotation remain open. CI/CD deferred.

### T053–T055 authenticated contributor dashboard | 2026-12-24

- Extracted frontend/arsr-dashboard from the existing frontend without changing public routes. No hostname, Git remote or new public API assigned. See BLOCKERS.txt D1–D6.
- FRONTEND.md excludes bank editing and the earlier CAPI19 deferral is superseded by md/CONTRIBUTOR_PAYMENT_ACCOUNT.md. The portal can submit new accounts and list masked history. No editing, verification or activation. CON-11 settlement display is deferred because CAPI16–18 supply earnings and successful history only. No settlement inferred.
- Independent npm ci, typecheck, lint and production build passed. 20 Chromium Playwright checks passed with mocked API responses on mobile and desktop including 320px overflow checks. Deployed session, CSRF, image persistence, bank account approval and Dosa ledger comparison still need real sandbox verification.

### Dashboard hostname decision | 2026-12-24

The user chose contributor.arsr.shop for both applications. This supersedes the pending hostname decision. The authenticated app has more specific routes and its own assets. The public application retains its wildcard. No new backend endpoints. Local dashboard lint/build, 4 Worker tests, 20 Playwright checks, Wrangler dry run, public frontend regression suite and loopback NGINX checks passed. Live edge deployment and session verification remain pending. See BLOCKERS.txt D1–D6.

### Single contributor repository | 2026-12-24

Supersedes the independent dashboard project and route plan above. The user chose frontend/arsr-contributor for both public and authenticated pages. One package, one build and the existing arsr-contributor Worker on contributor.arsr.shop/* serve both. The private code lives in src/features/dashboard and gateway/dashboard.js. The temporary standalone project was moved outside the repository. No new hostname or remote required.

npm ci, typecheck, lint and build passed. 11 gateway tests and 36 mocked Chromium tests passed, including public /contributor/appreciate and private login. Offline Wrangler deploy --dry-run passed. Deploy the three edge files first, then the existing Worker. Real authenticated AWS verification remains open in BLOCKERS.txt.

## Phase 5 — Operator console

- Public source in frontend/arsr-operator at 0c02e08. Seven isolated Node tests passed. The requested goat.arsr.shop console supplements the V1 manual operator workflow with read-only public checks. Existing private controls remain unchanged.
- Access, custom domain, MFA and authenticated sandbox access verified. Named production roles remain open.

### Phase 5.2 — Sandbox contributor management

- Approved extension to the manual V1 workflow. See md/OPERATOR_MANAGEMENT.md.
  T013 now has local API and UI coverage. Management remains opt-in and is
  separate from bank verification. No production role expansion or CI/CD.
- Local checks passed for Maven package (101 tests), disposable PostgreSQL 18
  with Flyway migration and validation (3 tests, 8 operator audit rows),
  operator Worker (13), contributor frontend (12 Node and 36 browser tests),
  NGINX ingress and infrastructure checks, Wrangler dry runs and simulated
  operator UI at 320 and 1280 pixels. Apple Silicon integration tests use a
  test image adapter after the existing native WebP encoder failed to load.
- Remaining sandbox acceptance includes MFA, live binding and credential setup,
  V6 deployment, Linux image validation and complete operator onboarding via
  the deployed Cloudflare and AWS path. No production release implied.

### Phase 5.3 — Operator bank review (2026-12-25)

- [x] Sandbox masked queue, account history, eligibility, explicit decisions and
  stale replacement protection through a separate bank credential. See
  md/OPERATOR_MANAGEMENT.md. Existing V5/V6 schema and audit protections retained.
- [x] Local core compilation, Maven sandbox package (101 tests) and isolated
  PostgreSQL migration/validation and HTTP tests (3 tests, 8 bank and 8 manager
  audit rows). Includes concurrent approval, stale replacement, rejection,
  blocking, unblocking and deactivation. Darwin image fixture used.
- [x] Operator 14 Node tests, contributor lint/build, 12 Node and 40 browser
  tests, mocked operator and bank UI at 320 and 1280 pixels, local NGINX and
  infrastructure checks and both Worker dry runs.
- [x] Sandbox onboarding, status changes, session revocation and audit confirmed.

### Phase 5.4 — Appreciation item management
- [x] Sandbox global item list, creation, versioned updates, activation and
  deactivation, active limit, operator audit, private proxy and dashboard.
### Phase 5.5 — Commission management
- [x] Sandbox current rate, history and immediate replacement with stale
  request protection and checkout coordination. See md/OPERATOR_MANAGEMENT.md.
- [x] Local Order Maven sandbox package (109 tests), scripts/check-pricing.sh
  (Flyway migrate/validate, one PostgreSQL HTTP test and five audit rows),
  15 operator and 12 contributor Node tests, 40 contributor browser tests,
  contributor lint/build, mocked operator, pricing and bank screens at 320
  and 1280 pixels, NGINX and infrastructure checks, two Worker dry runs.
- [x] Bank review, catalogue and commission management deployed. Sandbox checkout confirmed.

### Phase 5.6 — Operator transaction monitoring and payment investigation

- [x] Local read-only order filters, pagination and payment investigation,
  scoped keys, private ingress and opt-in operator screen. No schema changes.
  Contracts, limitations and deployment in md/OPERATOR_MANAGEMENT.md.
- [x] Offline sandbox Maven packages (109 Order, 130 Payment tests), two
  PostgreSQL HTTP integration tests, 16 operator and 12 contributor Node tests,
  40 contributor Playwright tests, mocked transaction, bank, pricing and
  directory screens at 320/1280, lint/build, NGINX checks and Worker dry runs.
- [x] Investigation rollout and authenticated sandbox lookup confirmed.

### T048 — 2026-12-25 sandbox delivery investigation

Template arsr_appreciation_confirmation (en) approved. The recipient confirmed one ₹51.20 acknowledgement. Order recorded UNKNOWN / SEND_UNCERTAIN after one attempt without a provider ID. The aggregate count of four measures four stages. The original cause is undetermined. Preserve the job and do not replay. Local adapter diagnostics record a fixed reason and HTTP status when available, with no provider body, credentials or exception details. Seven focused tests passed. Deployment and validation on a fresh opted-in sandbox order remain open.

### T048 — WhatsApp status tracking | local sandbox candidate

- [x] Order V7 append-only delivery events and summary, signed callbacks, job correlation, bounded metrics, gateway and NGINX allowlist. See md/WHATSAPP_DELIVERY.md.
- [x] Offline clean Order suite 110 passed. Disposable PostgreSQL Flyway migrate/validate and 23 integration tests passed including consent, concurrency and replay. Contributor gateway 13 and browser 40 passed. NGINX checks, Vite build, Wrangler dry-run and sandbox JAR succeeded.
- [x] Operator confirmed order_db backup, V7 migration and grants, strict TLS certificate replacement, Order deployment, direct challenge and signature rejection checks, NGINX routing and existing API checks on 2026-12-25.
- [x] Operator confirmed Meta verification and messages subscription. Signed sample reached the account check and was ignored as wrongAccount.
- [ ] Verify edge query redaction, confirm exact system token expiry and rotation owner, and verify delivery. Fresh consented sandbox send failed once with PROVIDER_REJECTED. Keep that job terminal. Local rejection diagnostics passed 8 focused and 111 total Order tests and sandbox packaging. Deployment and provider diagnosis remain open. Preserve the historical uncertain result. External alerts and production number remain open.
