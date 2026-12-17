# Deployment — local and sandbox

Proposed operational baseline; no infrastructure has been provisioned. Java Spring Boot Maven, React TypeScript Vite, PostgreSQL, Nginx, Docker Compose. Pin supported compatible versions in build files after checking installed JDK and framework requirements. Do not assume a particular cloud vendor.

## Topology
One server for initial sandbox: Nginx public ingress, static frontend, private contributor/order/payment containers, one PostgreSQL instance with three separate databases and credentials. Suggested internal ports 8081/8082/8083; DB5432 private. Only Nginx publishes public ports (80 redirect to443, HTTPS). Local development may bind service ports to loopback only. No Redis/broker. Separate persistent volumes for PostgreSQL and contributor images. Do not share writable volumes across services except explicitly required storage.

## Configuration
Use Spring profiles local/test/sandbox; production disabled until gates. Environment/secret store injection, no committed secrets, .env.example placeholders only. Required configuration: service DB URLs/users/passwords, scoped internal caller keys, provider test key ID/secret and separate webhook secret, AES key ring/current version, email HMAC and cursor HMAC keys, fee/tax bps, allowed origins, public URL, storage directory, deadlines, worker leases/retries, rate limits. Use independent keys per purpose. Validate config on startup; reject live provider keys and sandbox eligibility stub outside sandbox/test. Never print secrets. Local fake provider and WhatsApp adapter should be deterministic and explicitly selected.

## Build and startup
1. Install compatible JDK, Maven or wrapper, Node LTS, npm, Docker with Compose, Git. On Apple Silicon use native arm64 images where supported; document exceptions.
2. Create three DBs and least-privilege runtime/migration users with bootstrap script. No application superuser. Run Flyway independently per DB, include API schema amendments; Hibernate ddl-auto=validate.
3. Build each service using `mvn verify` (or `./mvnw verify` if wrapper exists); frontend `npm ci`, `npm run build`, tests. Use multi-stage images, non-root runtime, pinned base images and resource limits.
4. Start DB, run migrations, then services and Nginx. Proposed command `docker compose up --build -d` once compose file exists. Health checks must gate readiness; avoid assuming startup order means readiness.
5. Verify private health, public route allowlist, test contributor/catalogue/commission fixtures, fee preview and sandbox checkout. Use controlled HTTPS tunnel only for webhook testing, expose webhook path not internal routes. Rotate tunnel URLs/secrets as needed.

## Nginx routing
Explicit public API allowlist from API.md; route contributor endpoints to Contributor, catalogue/orders to Order, verification/webhook to Payment. Deny /internal and Actuator externally. SPA fallback only for browser routes, never API errors. Replace untrusted X-Request-ID and forwarding headers at trusted ingress; trust only configured proxy. HTTPS, no-store for sensitive responses, nosniff, referrer policy, CSP compatible with verified checkout origins. Enforce endpoint-specific body/rate limits from API and SECURITY; do not apply JSON parser to raw webhook before signature verification. Preserve raw body. Timeout budgets must exceed intended backend deadline with bounded margin (30s order operations, Nginx35s proposed). Exact header and webhook rate limits pending validation.

## Operations
Private Actuator readiness/liveness, Micrometer bounded tags, structured logs with correlation ID and no PII. Monitor DB connections, SQL latency, error rates, outbox/webhook/notification age, UNKNOWN payments, lease failures, unexpected captures and integrity conflicts. Configure alerts and responsible operator before live. Graceful shutdown: stop accepting requests, stop claiming jobs, allow bounded completion, rely on lease/version recovery. Never delete stuck financial events to clear alerts.

## Backup, restore and changes
Encrypted DB backups plus image volume and securely managed historical key recovery. Test restore to isolated environment, verify ledger/outbox/processed event consistency, reconcile provider before enabling checkout. Define RPO/RTO, retention and restore schedule before live. Deploy backward-compatible schema changes first; do not rewrite applied Flyway migrations. Roll back application only if schema compatible; otherwise forward fix. Do not restore one DB independently into live traffic without cross-service reconciliation. Document incident runbooks and manual audit trail.

## CI/CD and production gates
CI: build, lint/typecheck, unit/integration tests, migration checks, dependency/secret/image scans, frontend tests; publish immutable artifacts only after success. Sandbox deploy manual approval and smoke tests. Live deployment blocked by C06/CAPI19, provider KYC/Route/settlement and fee semantics, legal/RBI/tax/privacy/refund policies, mandatory refund/chargeback workflow, TLS/key rotation, backups, alerting and security review. No live credentials or real customer funds until explicit release authorization.


## Detailed specification supplement
Read RECOVERY_AND_COVERAGE.md, database/API_AMENDMENTS.md and the per-endpoint files under api/. Historical test budgets are not executed tests. Resolve documented conflicts before coding; do not invent missing historical approvals.
