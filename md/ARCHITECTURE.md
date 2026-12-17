# Appreciation Platform â€” Architecture

Version: 1.0 | Scope: V1 sandbox | Date: 2026-12-13

## 1. Purpose and constraints
India-first voluntary appreciation platform for manually approved individual contributors. Appreciators need no account. One fixed-price global item per order; no custom amounts. Operator manages onboarding, eligibility, catalogue and commission. No admin application or admin role database. Contributor personal details and appreciator consent must be respected. Real payments are blocked until regulatory, tax, provider and settlement requirements are resolved.

## 2. Technology and repositßory
- Java, Spring Boot, independent Maven projects; React, Vite, TypeScript mobile-first SPA.
- PostgreSQL instance with three isolated databases and credentials; Flyway migrations, Hibernate `ddl-auto=validate`.
- REST JSON, Nginx reverse proxy, Docker Compose, private networking. No message broker, Redis, Kubernetes or API gateway framework in V1.
- UUID v4 internal identifiers; provider identifiers retained separately. Money represented as integer paise (Java long/PostgreSQL BIGINT); UTC timestamps.

```text
appreciation-platform/
  contributor-service/   # independent pom.xml, Dockerfile
  order-service/         # independent pom.xml, Dockerfile
  payment-service/       # independent pom.xml, Dockerfile
  frontend/
  docs/
    REQUIREMENTS.md
    DECISIONS.md
    ARCHITECTURE.md
    DATABASE.md
    API_SPEC.md
    PAYMENT_FLOW.md
    SECURITY.md
    FRONTEND.md
    TESTING.md
  README.md
  AGENTS.md
  TASKS.md
```

## 3. Confirmed architecture decisions
| ID | Decision |
|---|---|
| ARC01 | Three independent services with domain ownership |
| ARC02 | Immutable financial ledger in Payment Service |
| ARC03 | Order calculates commercial pricing; Payment estimates provider fees |
| ARC04 | Order Service orchestrates payment initiation |
| ARC05 | Contributor Service aggregates authenticated dashboard |
| ARC06 | Order Service owns WhatsApp notifications |
| ARC07 | Independent order and payment state machines |
| ARC08 | UUID-only public order access; accepted V1 security limitation |
| ARC09 | Package by feature, with internal layers as needed |
| ARC10 | Common JSON response envelope across application APIs |
| ARC11 | Configurable timeouts, selective retries and durable recovery |
| ARC12 | Payment provider interface and adapters; Razorpay initially |

## 4. System context and deployment
```mermaid
flowchart TD
 A[Appreciator] --> N[Nginx HTTPS]
 C[Contributor] --> N
 N --> F[React SPA]
 N --> CS[Contributor Service]
 N --> OS[Order Service]
 N --> PS[Payment Service public endpoints]
 CS --> CD[(contributor_db)]
 OS --> OD[(order_db)]
 PS --> PD[(payment_db)]
 OS --> CS
 OS --> PS
 CS --> OS
 CS --> PS
 PS --> OS
 PS --> R[Razorpay]
 R -->|Webhook via HTTPS| N
 OS --> W[WhatsApp provider]
```
Nginx is the only public entry point. Internal endpoints are not routed publicly. Local suggested ports: contributor 8081, order 8082, payment 8083. Production uses a single server initially, persistent volumes, backups and restore tests. Single-server failure is an accepted initial availability limitation.

## 5. Service boundaries and data ownership
### Contributor Service
Owns contributor profile, unique username, category, authentication, sessions, account status, provider eligibility references, and dashboard aggregation. Operator-only onboarding and protected profile changes. Contributor may edit permitted profile fields. Payment eligibility requires active platform status and provider readiness. Provider onboarding mechanics remain unverified; any provider API calls must go through Payment Service.

### Order Service
Owns global catalogue, commission configuration, orders, pricing snapshots, appreciator optional name/phone/message, disclosure consent, separate communication consent, order lifecycle, expiry, orchestration and WhatsApp jobs. No direct payment-provider calls.

### Payment Service
Owns payment attempts, provider integration, signature verification, webhooks, reconciliation, actual provider charges, immutable financial ledger and payment-result outbox. No direct access to contributor or order databases.

Each service alone accesses its database. Cross-service references are UUIDs, not cross-database foreign keys. Exact schemas and API contracts belong in subsequent documents.

## 6. Frontend architecture
Public appreciation page makes two independent parallel requests for contributor profile and global catalogue. Proceed remains disabled until both succeed and contributor is eligible. No public earnings or appreciation counts. Select one item, enter optional details and consent, review total, then launch provider checkout. No appreciator login. After checkout display verified success, failure or pending; provide reference/receipt and permitted retry. Do not infer success from checkout UI alone.

```mermaid
sequenceDiagram
 participant F as Frontend
 participant C as Contributor Service
 participant O as Order Service
 par Profile
 F->>C: Fetch public profile
 and Catalogue
 F->>O: Fetch active items
 end
 F->>F: Enable proceed only when eligible and both succeed
```

## 7. Pricing and payment initiation
Order Service owns item price, global commission percentage, expected contributor entitlement and final payable amount. Payment Service estimates provider-specific fee and applicable tax. Commission is based on item price, not gateway fee. Preserve item name, price, commission rate/amount, estimated fee/tax and payable amount. Actual provider fee/tax is recorded separately. Fee pass-through and calculation basis require provider/legal validation; no assumed production fee formula.

```mermaid
sequenceDiagram
 participant F as Frontend
 participant O as Order Service
 participant C as Contributor Service
 participant P as Payment Service
 participant R as Razorpay
 F->>O: Create order (idempotent request)
 O->>C: Validate eligibility
 O->>P: Estimate gateway fee
 O->>O: Validate item and persist pricing snapshot; commit
 O->>P: Initiate payment attempt
 P->>P: Persist attempt; commit
 P->>R: Create provider order
 R-->>P: Provider order reference
 P->>P: Persist provider reference
 P-->>O: Checkout details
 O-->>F: Order UUID and checkout details
 F->>R: Provider checkout
```
Order creation and payment initiation must not hold DB transactions across network calls. Preserve order if initiation fails. Idempotency keys and durable attempt state prevent duplicate logical requests; uncertain provider outcomes require reconciliation before retry. Exact pricing confirmation API and idempotency contract are pending API design. Any price change before charge requires renewed user confirmation.

## 8. Payment verification and durable delivery
Payment Service verifies checkout signatures using server-stored provider order references, verifies raw-body webhook signatures with separate webhook secret, and checks provider payment mapping, amount, currency and captured status. Do not trust browser claims or unverified events. Deduplicate provider events and payment identifiers.

```mermaid
sequenceDiagram
 participant R as Razorpay
 participant P as Payment Service
 participant D as payment_db
 participant O as Order Service
 participant W as WhatsApp worker
 R->>P: Signed webhook
 P->>P: Verify and reconcile provider status
 P->>D: Atomic payment update + ledger + outbox
 P-->>R: Acknowledge durable processing
 P->>O: Deliver payment result via internal REST
 O->>O: Atomic idempotent order update + eligible notification job
 O-->>P: Acknowledge
 P->>D: Mark outbox delivered
 O->>W: Process notification job
```
Webhook and periodic provider verification complement one another. Persist jobs and event identities; protect concurrent processing. If Order Service is down, outbox delivery retries after restart. Receiver must be idempotent even when acknowledgement is lost. Prolonged unresolved events escalate to operator.

## 9. State management
Normal order transitions (conceptual labels):
```mermaid
stateDiagram-v2
 [*] --> CREATED
 CREATED --> PAYMENT_PENDING: Initiate attempt
 PAYMENT_PENDING --> CREATED: Definitive failure before deadline
 CREATED --> EXPIRED: 30-minute deadline
 PAYMENT_PENDING --> SUCCESSFUL: Verified accepted capture
 PAYMENT_PENDING --> EXPIRED: Deadline and definitive failure
```
Normal payment attempt transitions:
```mermaid
stateDiagram-v2
 [*] --> INITIATED
 INITIATED --> PENDING
 INITIATED --> FAILED: Definitive failure
 PENDING --> FAILED: Definitive failure
 PENDING --> SUCCESSFUL: Verified capture
```
- One order may have multiple attempts; at most one accepted successful payment. Enforce concurrency constraints and idempotency. Additional actual captures must be recorded and reconciled, not discarded.
- Retry only after definitive failure and before 30-minute order deadline. Preserve original order pricing and details.
- Deadline blocks new attempts, not reconciliation of an existing pending attempt. Late capture or contradictory provider events require explicit recovery handling; normal diagrams do not cover every anomaly.
- Settlement status is independent of payment status. No settlement execution or schema finalized.

## 10. Financial ledger
Payment Service owns append-only financial records, not a full double-entry accounting system. Persist verified payment status, corresponding ledger records and outbox atomically. Record actual collected amount, commission, contributor entitlement, estimated and actual gateway fee/tax distinctly. Later adjustments append entries rather than overwrite history. Record additional captures and dispute/chargeback adjustments. Contributor entitlement is not proof of bank settlement. Exact ledger schema, reconciliation policy and tax accounting remain pending.

## 11. Contributor dashboard
Contributor Service validates its own authenticated session, derives contributor UUID from it, and retrieves scoped data from Order and Payment Services via internal REST. Order provides paginated transaction history and consent-filtered details; Payment provides earnings and payment status. Join by stable order identifiers, avoid N+1 calls. No duplicate dashboard database. Do not silently present missing financial data as zero. Eventual consistency between services is expected; exact partial-failure response contract remains open.

Proposed endpoints: `GET /api/v1/contributors/me/dashboard/summary`, `GET /api/v1/contributors/me/transactions`. No CSV/PDF exports in V1.

## 12. WhatsApp acknowledgement
Order Service owns notification integration behind a provider interface. After accepted successful payment, atomically persist eligible notification job with order update. Require phone and communication consent; disclosure consent is separate. No failed-payment messages. Deduplicate jobs; notification failures never change payment/order success. No dedicated notification service. Delivery policy must respect provider consent requirements; exact retry limits remain open.

## 13. API conventions
Public prefix `/api/v1`; internal prefix `/internal/v1`. All application JSON responses use seven fields, including failures:
```json
{
  "success": true,
  "code": "SUCCESS",
  "message": "Operation completed successfully",
  "data": {},
  "errors": [],
  "requestId": "req-12345",
  "timestamp": "2026-12-13T16:26:00Z"
}
```
```java
public record ApiResponse<T>(boolean success, String code,
    String message, T data, List<ApiError> errors,
    String requestId, Instant timestamp) {}
```
Errors use `data: null` and structured error entries (`field`, `code`, `message` where applicable). Keep all seven fields present. Use actual HTTP status (200, 201, 202, 400, 401, 403, 404, 409, 429, 500, 502, 503, 504 as appropriate); avoid 204 for enveloped APIs. Provider-required webhook and infrastructure endpoints are exceptions. Use camelCase, UTC ISO 8601, centralized exception handling including security/validation errors. Never expose stack traces. Propagate `X-Request-ID`.

Indicative endpoints, not final API specification:
| Owner | Method and path |
|---|---|
| Contributor | GET /api/v1/public/contributors/{username} |
| Contributor | POST /api/v1/contributors/login |
| Contributor | GET /api/v1/contributors/me |
| Contributor | PATCH /api/v1/contributors/me/profile |
| Contributor | GET /internal/v1/contributors/{id}/payment-eligibility |
| Order | GET /api/v1/appreciation-items |
| Order | POST /api/v1/orders |
| Order | GET /api/v1/orders/{id}/status |
| Order | POST /internal/v1/orders/{id}/payment-result |
| Payment | POST /internal/v1/payments/fee-estimate |
| Payment | POST /internal/v1/payments |
| Payment | POST /api/v1/payments/verify |
| Payment | POST /api/v1/webhooks/razorpay |

Logout, password change, retry, receipt and internal dashboard contracts remain to be specified.

## 14. Security
Contributor email/password login; securely hashed passwords, Spring Security server-side sessions with Spring Session JDBC. Secure HttpOnly SameSite cookies, CSRF protection, logout and deactivation invalidate sessions. No JWT/Redis. Session expiry and recovery policy pending.

```mermaid
sequenceDiagram
 participant F as Frontend
 participant C as Contributor Service
 participant D as contributor_db
 F->>C: Login
 C->>D: Verify password and persist session
 C-->>F: Session cookie
 F->>C: Authenticated request
 C->>D: Validate session and active account
 F->>C: Logout with CSRF protection
 C->>D: Invalidate session
```
Internal REST uses service-specific API keys, private network, endpoint authorization and encrypted production transport. Bind authenticated identity to credential rather than trusting `X-Service-Name`; proposed token header `X-Internal-Token`. Rotate secrets.

ARC08 explicitly accepts UUID-only public order access for V1. UUID is not authentication: possession grants access to permitted information. Expose only minimal status and non-sensitive receipt/reference information; no phone, name, message or internal ledger. Apply HTTPS, rate limiting and retry eligibility checks. Payment verification still requires provider verification. Reassess UUID-only access before production. Do not log personal data, secrets or signatures. Data retention policy pending legal review.

## 15. Provider isolation
Only Payment Service contacts payment providers. Core uses normalized internal models; adapter-specific DTOs stay inside adapter packages. Record provider per attempt; configuration selects provider for new attempts. Existing attempts retain original provider. Razorpay only in V1.
```java
public interface PaymentProvider {
    FeeEstimate estimateFee(FeeEstimateRequest request);
    ProviderOrder createOrder(CreateOrderRequest request);
    PaymentDetails fetchPayment(String providerPaymentId);
    boolean verifyPaymentSignature(PaymentVerificationRequest request);
    ProviderEvent parseAndVerifyWebhook(WebhookRequest request);
}
```
Illustrative interface; reconciliation may require additional provider lookup operations. Settlement interfaces deferred. Razorpay test/live credentials isolated; test mode payment has been manually demonstrated, not integrated into backend yet.

## 16. Reliability and background jobs
Configurable initial defaults: connection timeout 2s, internal response timeout 5s, provider response timeout 10s, up to 2 immediate retries for safe operations, durable retry initial delay 5s and maximum interval 15min, exponential backoff with jitter. These are not measured production settings. Orchestration timeout budgets must account for nested calls.

Spring `@Scheduled` plus persistent PostgreSQL job state, retry count, next attempt time, concurrency protection and restart recovery. Contributor owns session cleanup; Order owns expiry and notifications; Payment owns outbox and payment reconciliation. No external scheduler.

| Failure | Behaviour |
|---|---|
| Eligibility or fee estimation unavailable | Block new order/payment initiation |
| Provider unavailable | Show temporary unavailability |
| Initiation timeout | Preserve order/attempt; reconcile before retry |
| Order unavailable after capture | Durable outbox retries |
| Duplicate webhook or delivery | Idempotent processing |
| Notification failure | Successful payment remains successful |
| Database unavailable | Fail safely; never claim uncommitted success |
| Dashboard upstream unavailable | Explicit unavailable/partial result, never fabricated totals |

Never blindly retry uncertain financial writes. Exact escalation thresholds, job leases and provider recovery procedures pending detailed design.

## 17. Java package organization
Package by feature; use controller/service/repository/entity/dto layers inside features as needed. Example Payment Service:
```text
com.appreciation.payment/
  payment/
  provider/
    PaymentProvider.java
    PaymentProviderType.java
    PaymentProviderFactory.java
    model/
    razorpay/
      RazorpayPaymentProvider.java
      RazorpayClient.java
      RazorpayConfig.java
      RazorpayMapper.java
      dto/
  webhook/
  ledger/
  outbox/
  reconciliation/
  config/
  security/
  common/
```
Contributor features include profile, auth, eligibility, dashboard; Order features include catalogue, pricing, order, notification. Keep domain entities internal and expose DTOs. Package names are proposed conventions; no shared domain database or mandatory shared Maven module.

## 18. Configuration and observability
Spring YAML and environment variables; local/test/prod profiles, `.env.example` placeholders, real secrets excluded from Git. Separate sandbox/live credentials. No config server/Vault initially. SLF4J/Logback structured JSON, request IDs, Actuator and Micrometer; restrict metrics/health exposure. Track latency, errors, provider failures, payment status, DB pool, outbox backlog and job age. Centralized monitoring and distributed tracing deferred.

## 19. Testing and implementation workflow
Implement small feature, manually verify, automate tests, mark complete. JUnit 5, Mockito, Spring Boot Test, MockMvc, Testcontainers PostgreSQL, WireMock, Vitest, Playwright, Postman and Razorpay Test Mode. Cover success/failure/pending, invalid signatures, duplicate events and attempts, late capture, expiry, consent, unauthorized access, pricing, outbox recovery, service restart and dependency failures. Test mobile browser checkout. Never use live money in sandbox tests.

## 20. Open decisions and production gates
- Settlement: provider-supported split vs platform collection, instant settlement feasibility, failed settlement recovery, settlement schema/API and reconciliation. No final money-flow architecture yet.
- Business registration, RBI/legal review, provider approval and contributor KYC, gateway fee pass-through, GST/TDS/invoicing, privacy/retention, terms, mandatory refund and dispute handling. No voluntary refunds in V1; legal/provider-required reversals must be honoured.
- Exact provider fee formula and rounding, pricing confirmation contract, session expiry/password recovery, receipt recovery, late capture transitions, retry/escalation limits, dashboard partial failure contract.
- Exact database schemas, constraints, API contracts, deployment configuration and test cases are subsequent deliverables.

All 12 architecture discussions are confirmed. Illustrative interfaces, endpoints, diagrams and operational defaults are design guidance, not implemented or independently validated contracts. This document does not authorize real-money operation.