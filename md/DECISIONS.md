# Appreciation Platform â€” Engineering Decisions

**Version:** 1.0-draft  
**Date:** 2026-12-13  
**Scope:** V1  
**Status:** Accepted decisions; production readiness remains conditional.

This decision log complements `REQUIREMENTS.md`. Requirements describe what the product must do; this document records engineering choices and their rationale. Codex and developers should preserve these decisions unless an explicit revision is approved. Revisit conditions below are proposed review triggers, not automatic authorization to change architecture.

## D01 â€” Microservices
- **Status:** Accepted.
- **Decision:** Three independent Java Spring Boot Maven applications: Contributor Service, Order Service and Payment Service.
- **Alternatives:** Modular monolith.
- **Rationale:** Explicit domain ownership and independent builds, deployments and scaling.
- **Trade-off:** More network failures, operational overhead and distributed consistency concerns.
- **Revisit when:** Operational complexity outweighs the benefits of independent services.

## D02 â€” Monorepo
- **Status:** Accepted.
- **Decision:** One Git repository containing all three services, frontend and shared documentation. Each backend service has its own `pom.xml` and independent build lifecycle.
- **Alternatives:** Separate repositories.
- **Rationale:** Simplifies cross-service changes, documentation and Codex context.
- **Trade-off:** Less granular repository access control.
- **Revisit when:** Independent teams or access-control requirements justify separate repositories.

## D03 â€” Database isolation
- **Status:** Accepted.
- **Decision:** One PostgreSQL instance with `contributor_db`, `order_db` and `payment_db`. Each service has independent credentials, migrations and exclusive ownership of its database. No direct cross-service database queries.
- **Alternatives:** Shared database; separate PostgreSQL instances.
- **Rationale:** Preserve logical isolation while reducing infrastructure cost.
- **Trade-off:** Shared infrastructure remains a common failure domain.
- **Revisit when:** Capacity, availability or regulatory isolation requirements demand separate instances.

## D04 â€” REST communication
- **Status:** Accepted.
- **Decision:** REST/JSON for inter-service communication, with timeouts, idempotency and durable database-backed retries where needed. No Kafka or RabbitMQ in V1.
- **Alternatives:** Asynchronous messaging; hybrid REST and messaging.
- **Rationale:** Simpler development, debugging and infrastructure.
- **Trade-off:** Runtime dependencies and partial failures require explicit recovery.
- **Revisit when:** Measured delivery volume or decoupling needs justify messaging infrastructure.

## D05 â€” Nginx reverse proxy
- **Status:** Accepted.
- **Decision:** Nginx provides public routing and HTTPS termination. Internal endpoints must not be publicly routed. Direct service ports may be used locally.
- **Alternatives:** Direct public service access; Spring Cloud Gateway.
- **Rationale:** Single public entry point with minimal overhead.
- **Trade-off:** Routing and access rules require careful configuration.
- **Revisit when:** Advanced gateway policies or routing requirements emerge.

## D06 â€” Frontend stack
- **Status:** Accepted.
- **Decision:** React, Vite and TypeScript; mobile-first responsive UI; static production build served by Nginx. No server-side rendering in V1.
- **Alternatives:** Next.js, Angular, plain HTML/CSS/JavaScript.
- **Rationale:** Lightweight development and reusable typed components without a frontend application server.
- **Trade-off:** Dynamic social link previews and SEO may require additional work.
- **Revisit when:** Discoverability or link-preview requirements justify server rendering.

## D07 â€” Contributor authentication
- **Status:** Accepted.
- **Decision:** Email/password authentication using Spring Security and server-side sessions via Spring Session JDBC and PostgreSQL. Use Secure, HttpOnly and SameSite cookies in production, CSRF protection, and session invalidation on logout or deactivation. No JWT or Redis in V1.
- **Alternatives:** JWT access tokens; access and refresh tokens.
- **Rationale:** Straightforward session revocation and limited authenticated user scope.
- **Trade-off:** Persistent session storage and cleanup required.
- **Open:** Session expiration and password recovery policies.
- **Revisit when:** Authentication across additional clients or services requires a different model.

## D08 â€” Internal service authentication
- **Status:** Accepted.
- **Decision:** Service-specific API keys plus private networking, endpoint-level authorization, encrypted production communication and credential rotation. Use service identity and secret headers such as `X-Service-Name` and `X-Internal-Token` (exact contract belongs in API_SPEC.md).
- **Alternatives:** Network isolation alone; service JWTs; mTLS.
- **Rationale:** Simple authenticated service communication without an identity server.
- **Trade-off:** Secret distribution and rotation must be managed securely.
- **Revisit when:** Service count or security requirements justify stronger identity infrastructure.

## D09 â€” UUID v4 identifiers
- **Status:** Accepted.
- **Decision:** Platform-generated entity IDs use Java UUID and PostgreSQL native UUID columns. Provider identifiers retain their original format in separate fields.
- **Alternatives:** Sequential BIGINT, UUID v7, hybrid internal/external IDs.
- **Rationale:** Independent identifier generation across services.
- **Trade-off:** Larger indexes and poorer insertion locality than sequential IDs. UUIDs are not authorization credentials.
- **Revisit when:** Measured index performance warrants a different strategy.

## D10 â€” Flyway migrations
- **Status:** Accepted.
- **Decision:** Versioned SQL migrations per service in `src/main/resources/db/migration/`. Maintain migration history in Git; never modify applied migrations. Hibernate uses `spring.jpa.hibernate.ddl-auto=validate` rather than automatic schema changes.
- **Alternatives:** Liquibase, Hibernate schema generation, manual scripts.
- **Rationale:** Repeatable, auditable database evolution.
- **Trade-off:** Schema changes require explicit migration planning.
- **Revisit when:** Migration tooling no longer meets deployment needs.

## D11 â€” Transactional Outbox
- **Status:** Accepted.
- **Decision:** Persist payment state and its outbound event atomically in Payment Service. A background worker delivers the event to Order Service through REST, using durable retries, exponential backoff and idempotent receiving logic. Escalate persistent delivery failures for operator review.
- **Alternatives:** Immediate retries alone; distributed transactions; manual reconciliation alone.
- **Rationale:** Prevent loss of payment-result notifications after crashes or service outages.
- **Trade-off:** Eventual consistency and possible duplicate deliveries; exactly-once delivery is not assumed.
- **Revisit when:** Delivery scale or latency warrants a message broker.

## D12 â€” Background processing
- **Status:** Accepted.
- **Decision:** Spring `@Scheduled` with PostgreSQL-backed durable job state, retry counts, next execution timestamps, concurrency protection and restart recovery. Contributor Service handles session cleanup; Order Service handles unpaid order expiration; Payment Service handles outbox delivery, payment reconciliation and WhatsApp acknowledgements.
- **Alternatives:** Quartz, separate workers, message queues.
- **Rationale:** Avoid additional scheduling infrastructure.
- **Trade-off:** Job claiming, failure recovery and duplicate side effects require explicit handling.
- **Revisit when:** Job volume or resource isolation requires dedicated workers.

## D13 â€” Immutable financial ledger
- **Status:** Accepted.
- **Decision:** Separate immutable financial ledger; integer paise stored as BIGINT. Preserve item prices, commission rates, appreciation amount, gateway charges, applicable taxes, contributor earnings and total paid. Record estimated and actual gateway fees separately. Corrections use additional entries, not historical overwrites. Full double-entry accounting and settlement accounting are deferred.
- **Alternatives:** Financial fields only in orders/payments; complete double-entry accounting.
- **Rationale:** Financial traceability and reconciliation without premature accounting complexity.
- **Trade-off:** Ledger ownership, schema and reconciliation rules require detailed design; this is not a complete accounting system.
- **Revisit when:** Settlement, tax or accounting obligations require more comprehensive controls.

## D14 â€” Configuration and secrets
- **Status:** Accepted.
- **Decision:** Spring Boot YAML configuration and environment-specific profiles (local, test, prod). Inject secrets through environment variables. Commit only non-sensitive configuration and `.env.example` placeholders. Exclude actual secret files from Git; separate sandbox and production credentials and restrict production secret access.
- **Alternatives:** Spring Cloud Config, Vault, cloud-managed secrets services.
- **Rationale:** Minimal infrastructure and clear environment separation.
- **Trade-off:** Secure provisioning and rotation require operational procedures.
- **Revisit when:** Deployment scale or compliance requirements justify managed secrets.

## D15 â€” Observability
- **Status:** Accepted.
- **Decision:** SLF4J/Logback structured JSON logs, propagated `X-Request-ID`, Spring Boot Actuator and Micrometer metrics. Restrict health and metrics endpoints. Exclude sensitive personal information, credentials and secrets from logs. Track API latency/errors, payment outcomes, provider failures, database pool usage, outbox backlog and job failures.
- **Alternatives:** Basic logs and health checks only; full centralized observability stack.
- **Rationale:** Meaningful visibility without unnecessary infrastructure.
- **Trade-off:** Centralized logging and distributed tracing are deferred; cross-service investigation may be more manual.
- **Revisit when:** Incident investigation or monitoring requirements justify centralized tooling.

## D16 â€” Docker Compose deployment
- **Status:** Accepted.
- **Decision:** Independent backend Dockerfiles and Docker Compose orchestration, initially on one server. Private container networking, persistent PostgreSQL storage, regular backups and Nginx as the only public entry point. React static build served by Nginx. No Kubernetes in V1.
- **Alternatives:** Direct JAR deployment, Kubernetes, managed container services.
- **Rationale:** Repeatable deployments with low operational complexity.
- **Trade-off:** Single-server deployment is a single point of failure. Production suitability must be assessed before real payments.
- **Revisit when:** Availability, recovery or capacity requirements exceed a single server.

## D17 â€” Manual and automated testing
- **Status:** Accepted (A + C).
- **Decision:** Combine incremental manual verification with automated unit, integration and critical end-to-end tests. Use Postman and browser/mobile testing; JUnit 5, Mockito, Spring Boot Test, MockMvc, Testcontainers with PostgreSQL, WireMock, Vitest, Playwright and Razorpay Test Mode as appropriate.
- **Alternatives:** Manual testing alone; unit tests plus manual API tests; strict coverage thresholds.
- **Rationale:** Verify each small feature while protecting critical financial and privacy behaviour.
- **Trade-off:** Automated tests require maintenance and execution time.
- **Required scenarios:** Successful/failed/pending payments, duplicate attempts and webhooks, invalid signatures, order expiration, service outages, outbox recovery, commission calculation, unauthorized access and consent enforcement.
- **Revisit when:** Regression risk or release frequency requires broader automation.

## Additional previously accepted decisions

| ID | Decision | Rationale / constraint |
|---|---|---|
| D18 | Contributor and Appreciator terminology | Avoid restricting the platform to content creators. |
| D19 | Independent frontend API calls for contributor profile and global items | Simpler V1; no BFF or aggregation layer. Handle loading and errors independently and disable proceeding until required data is available. |
| D20 | Manual operator onboarding and administration; no dedicated admin application | Keep V1 operational scope small. |
| D21 | Global fixed-price catalogue, one item per order; no appreciator login | Simple appreciation journey and centralized pricing. |
| D22 | Provider-independent payment integration, Razorpay sandbox initially | Isolate provider-specific logic in Payment Service and preserve future provider flexibility. |
| D23 | Separate payment and settlement lifecycles | A successful payment does not establish successful contributor settlement. |
| D24 | Correctness before premature optimization | No additional caching infrastructure or aggregation solely for speculative performance improvements. |

## Deferred decisions and launch blockers

- Settlement execution, instant settlement feasibility, money-flow model and settlement failure recovery.
- Taxation, GST/TDS obligations, invoicing and accounting treatment after CA consultation.
- Provider approval and legal validation of passing gateway charges to appreciators.
- Business registration, regulatory compliance, provider approval, KYC, privacy policy, terms and mandatory refund/dispute obligations before real payments.
- Password recovery, session expiration, detailed data retention, retry schedules and operational alert thresholds.
- Exact API contracts, database schemas, ledger ownership and production deployment sizing belong in subsequent design documents.

Sandbox development may proceed. These decisions do not establish production readiness or provider approval. No real payments should be accepted until applicable launch blockers are resolved.

## Decision maintenance

Record new or revised decisions with a unique ID, status, context, alternatives, chosen approach, rationale, trade-offs and revisit conditions. Preserve superseded decisions and link their replacements. Do not silently change accepted decisions during implementation. Proposed review triggers and detailed implementation suggestions in this document should be validated when writing the relevant design specifications.