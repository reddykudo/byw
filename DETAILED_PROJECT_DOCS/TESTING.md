# Testing — V1 acceptance strategy

Read the five original specifications, API amendments, PAYMENT_FLOW, SECURITY and FRONTEND. All tests below are planned, not executed. Test sandbox only; no real money or personal data. Counts in API design are scenario allocations, not a substitute for coverage.

## Toolchain and execution
JUnit 5, Mockito for isolated collaborators, MockMvc and Spring Security Test for HTTP, PostgreSQL Testcontainers for Flyway and concurrency, WireMock for REST/provider failures, jqwik for money and state invariants. Maven Surefire unit tests and Failsafe integration tests; `mvn verify` per service. Vitest for frontend units and Playwright for browser journeys. Use injected Clock, deterministic fixtures, barriers/latches instead of sleeps, bounded test timeouts and isolated databases. Never substitute H2 for PostgreSQL locking, partial indexes or triggers. Provider sandbox smoke tests opt-in, separate from CI; never commit credentials.

## Acceptance matrix
| Area | Required scenarios |
|---|---|
| Migrations | Empty DB migration, Hibernate validate, all checks/FKs/unique and partial indexes, three isolated DB users, audit triggers, immutable snapshots, API amendments applied once |
| Common HTTP | Every documented response code, envelope, strict JSON unknown/duplicate/coercion, UUID v4, request ID, body/query limits, media types, no-store, timeout mapping |
| Contributor auth | Valid/invalid login, generic errors, 5 failures/15m lock, concurrent failures, fixed24h session, rotation, CSRF, forced change, blocked/deleted, logout, password change and revocation |
| Profile | Public active only, owner-only mutations, allowed fields, Unicode bounds, image decoding/type/size, safe links, rollback and audit, no PII leakage |
| Catalogue | Active nondeleted only, deterministic ordering, empty list, max20, one SELECT, no writes |
| Pricing | Integer paise, HALF_UP commission, fee fixed point, zero rates, boundaries, overflow, invalid config, smallest valid solution, changed pricing requires explicit reconfirmation |
| Order creation | Same-key duplicate, concurrent keys, inactive contributor/item, immutable snapshot, consent combinations, atomic reservation/order/details, lost response, stale reservation recovery |
| Payment aggregate | Unique business order, provider create timeout UNKNOWN, no blind recreate, response association mismatch, durable retry reservation, expiry and version fencing |
| Verification | Invalid signature, wrong stored provider order, wrong amount/currency, authorized not captured, webhook/callback race, verified late capture, one accepted payment, unexpected extra capture ledger |
| Webhooks | Raw bytes signature, invalid/duplicate/conflicting event, durable receipt before200, unknown association, worker lease expiration, stale worker fencing, retry exhaustion |
| Order events | All event types/versions, canonical hash golden vectors, identical/conflicting duplicates, wrong contributor/payment aggregate, seven exact financial comparisons, missing association recovery, stale/equal/newer/gapped revisions, stale success reconciliation, terminal success |
| Atomicity | Inject failure at each write and before/after commit, rollback ledger/outbox together, rollback processed event/order/job/audit together, response loss then same event/key |
| Retry/expiry | Definitive failure only, unresolved suppresses retry, same key after timeout, checkout recovery, deadline equality, retry vs capture vs expiry races, late success |
| History/dashboard | Owner isolation, generic404, cursor tamper/cross-owner/precision, unsigned UUID order, limit+1, all 16 sharing/presence combinations, missing key/tag failure, no partial enrichment, exact financial ID set, signed adjustments, IST month boundaries |
| WhatsApp | Consent+phone required, unique job, success only, provider accepted vs delivered, safe retries, UNKNOWN no blind retry, lease fencing, no PII logs |
| Frontend | Price reconfirmation, duplicate clicks, lost responses, pending/retry/expiry/receipt, callback not proof, polling stop/pause, stale response, auth/CSRF, accessibility, mobile layout |
| Security | Public internal route denial, scoped key matrix, credential rotation identity, rate limits, trusted proxy, SQL injection, XSS, file upload abuse, no secret/PII in logs or storage |

## Concurrency and fault injection
Run concurrent transactions with real PG connections. Verify one accepted capture per aggregate, one event reservation per UUID, one WhatsApp job per order, one processing retry per aggregate. Exercise two different orders sharing conflicting event UUID, same order different events, callback/webhook/reconciliation overlap, expiry vs late success, crash after provider request, crash after DB commit before HTTP response. Verify no network in active transaction using test interceptors. Assert state, row counts, immutable values, audit and ledger entries after each failure. Do not claim exactly-once external charging.

## Performance and observability
Seed representative 1m-order history dataset; EXPLAIN ANALYZE keyset queries, verify index shape and no N+1. Proposed p95 targets: validation20ms, history DB100ms, detail anonymous150ms/consented200ms, list default200ms/max500ms. Measure with documented hardware, warmup and load; these are targets, not guarantees. SQL statement timeout3s and lock2s where specified; test actual cancellation, not just annotations. Verify endpoint budgets and bounded retry, rate bucket sharing, bounded metric labels, no PII, alerts on integrity conflicts and stuck jobs. Test backup/restore in disposable environment.

## Release evidence
Record command, commit, environment, date, pass/fail/skip counts and known limitations in TASKS. A task is done only after its acceptance checks pass. CI must fail on migration, security or financial invariant failures. Sandbox end-to-end: contributor fixture -> preview -> create -> provider test checkout -> verified capture -> ledger/outbox -> receipt -> dashboard/history -> optional fake WhatsApp. Live release additionally requires provider, settlement, legal, tax, privacy and operational gates; passing sandbox tests does not authorize production.


## Detailed specification supplement
Read RECOVERY_AND_COVERAGE.md, database/API_AMENDMENTS.md and the per-endpoint files under api/. Historical test budgets are not executed tests. Resolve documented conflicts before coding; do not invent missing historical approvals.
