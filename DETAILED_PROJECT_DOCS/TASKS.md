# Implementation tracker — V1 sandbox

Status: design baseline, implementation not verified. Every checkbox starts unchecked; update only after evidence. Existing docs complete per user, but API amendments must be applied to migrations. Dependencies are ordered; independent tasks may run in parallel. Each task should be a small reviewable change.

## M00 — Repository and contract review
- [ ] T001 Locate five original specs and API bundle; preserve originals; record conflicts and latest amendments.
- [ ] T002 Verify JDK/Maven/Node/Docker versions; choose compatible pinned versions.
- [ ] T003 Scaffold three independent Maven services and frontend; package by feature.
- [ ] T004 Add gitignore, env example, local compose skeleton and CI checks.

Gate: clean builds, no secrets, documented source map.

## M01 — Database and shared foundations
- [ ] T005 Bootstrap three DBs/users; test cross-DB denial.
- [ ] T006 Contributor Flyway C01–C05/C07 + Spring Session; omit C06.
- [ ] T007 Order Flyway O01–O08 including payment_order_id, revision, event version/hash amendments.
- [ ] T008 Payment Flyway P01–P09 including snapshots/expiry/revision and retry operation/index amendments.
- [ ] T009 Verify constraints, audit triggers, immutable fields, indexes and Hibernate validate using Testcontainers.
- [ ] T010 Implement response envelope, strict JSON, UUID validation, correlation, exception mapping per service.
- [ ] T011 Implement scoped internal auth, deadlines, rate limits and secret validation.
- [ ] T012 Implement AES-GCM key ring, HMAC lookup/cursor and test vectors; no PII logs.

Gate: real PG migrations and common contract/security tests pass.

## M02 — Contributor
- [ ] T013 Operator fixture/onboarding and category seeds, audit.
- [ ] T014 CAPI01 public profile.
- [ ] T015 CAPI03/05/06 login/session/CSRF with lock and rotation.
- [ ] T016 CAPI04/07 logout/password and session revocation.
- [ ] T017 CAPI08/09 profile read/edit and image storage.
- [ ] T018 Isolated sandbox eligibility stub; production fail closed; CAPI19 deferred.

Gate: owner isolation, authentication and profile tests pass.

## M03 — Catalogue and pricing
- [ ] T019 Seed global items and commission through audited operator workflow.
- [ ] T020 OAPI01 catalogue.
- [ ] T021 Payment fee estimate and overflow-safe fixed point tests.
- [ ] T022 OAPI02 price preview with validated internal client.

Gate: exact paise arithmetic, no writes on preview, changed price cases tested.

## M04 — Order and payment creation
- [ ] T023 Order request validation, consent encryption and snapshot calculation.
- [ ] T024 Permanent idempotency reservation and atomic order creation.
- [ ] T025 PaymentProvider boundary and fake adapter.
- [ ] T026 Payment aggregate creation and unique association, version-fenced claim.
- [ ] T027 Razorpay sandbox adapter create/fetch, validate provider responses; verify docs and sandbox behaviour.
- [ ] T028 OAPI03 orchestration, association persistence and uncertain response recovery.

Gate: one aggregate per order, no network in tx, no blind provider recreation.

## M05 — Verified capture and events
- [ ] T029 Checkout verification endpoint and signature tests.
- [ ] T030 Raw webhook verification and durable inbox.
- [ ] T031 Worker claim/lease/version fencing and provider evidence fetch.
- [ ] T032 Payment attempt state machine and accepted capture transaction.
- [ ] T033 Immutable financial ledger, unexpected capture and fee adjustment handling.
- [ ] T034 Atomic payment revision/event/outbox and durable delivery worker.
- [ ] T035 OAPI09 strict event DTOs and canonical fingerprint golden vectors.
- [ ] T036 OAPI09 association/snapshot/revision validation and recovery outside tx.
- [ ] T037 OAPI09 atomic state/job/audit/dedup commit, late success and rollback tests.

Gate: callback/webhook races, duplicate events and capture conflicts pass; no duplicate entitlement.

## M06 — Status, retry and recovery
- [ ] T038 Payment aggregate status and exact retry operation status.
- [ ] T039 OAPI04 read-only status/receipt and fail-closed checkout.
- [ ] T040 Payment atomic retry authorization and processing unique index.
- [ ] T041 OAPI05 retry orchestration and same-key recovery.
- [ ] T042 Expiry scheduler and unresolved payment reconciliation.
- [ ] T043 Stale idempotency/outbox/webhook recovery and operator escalation.

Gate: lost responses, expiry races, no successful regression, no unsafe retry.

## M07 — History and notifications
- [ ] T044 OAPI07 cursor list and consent-first projection.
- [ ] T045 OAPI08 own transaction detail.
- [ ] T046 Payment batch financial summary and dashboard summary.
- [ ] T047 CAPI16/17/18 enrichment and exact ID/owner checks.
- [ ] T048 WhatsApp worker with fake adapter, consent, unique job, safe retry/UNKNOWN.

Gate: all consent combinations, no partial enrichment, signed ledger totals and notification dedup.

## M08 — Frontend
- [ ] T049 App shell, API client, accessible shared UI.
- [ ] T050 Public contributor page, catalogue, preview and optional consent form.
- [ ] T051 Order create, checkout adapter and callback verification.
- [ ] T052 Status polling, receipt, explicit retry and lost-response handling.
- [ ] T053 Contributor login, session/CSRF and forced password change.
- [ ] T054 Dashboard, history/detail and profile editing.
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
C06/CAPI19 real eligibility and bank verification; settlement/Route/split/instant payout and recovery; legal/RBI/provider approval, GST/TDS/invoice and fee variance policy; mandatory refund/chargeback operations; privacy retention/withdrawal/erasure; production key rotation/TLS, operational SLOs and alert delivery. No live money until resolved.

## Evidence template
Task ID | status (pending/in progress/blocked/done) | commit or changed files | commands and actual results | blockers | next action. Progress = completed tasks / 62; deferred items excluded. Do not count design documentation as implementation.


## Detailed specification supplement
Read RECOVERY_AND_COVERAGE.md, database/API_AMENDMENTS.md and the per-endpoint files under api/. Historical test budgets are not executed tests. Resolve documented conflicts before coding; do not invent missing historical approvals.
