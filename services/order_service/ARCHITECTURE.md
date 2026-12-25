# Order service

## Catalogue

The `catalogue` feature serves [OAPI01](../../DETAILED_PROJECT_DOCS/api/order/OAPI01_CATALOGUE.md) and [OAPI02](../../DETAILED_PROJECT_DOCS/api/order/OAPI02_PRICE_PREVIEW.md). Order creation reuses the price preview service.

| Package under `in.byw.order.catalogue` | Responsibility |
| --- | --- |
| `domain` | Validate each appreciation item's UUID, name, icon and whole-rupee price. |
| `application` | List items, enforce the 20-item limit and check the fee estimate against the item price with overflow-safe arithmetic. Interfaces define what the use cases need from storage, Payment and logging. |
| `adapter.web` | Validate HTTP inputs and build the existing response envelope. Shared error mapping lives in `order.api`. |
| `adapter.persistence` | Run one read-only PostgreSQL query and close the transaction before returning. |
| `adapter.http` | Call Payment for the read-only estimate. Limit retries to two within the caller's remaining time. |
| `configuration` | Wire the sandbox beans and map application events to structured log levels. |

The domain and application code depend only on Java and the shared `order.application.Deadline` interface. The adapters depend on the application interfaces.

## Order creation

[OAPI03](../../DETAILED_PROJECT_DOCS/api/order/OAPI03_ORDER_CREATION.md) uses the existing `sandbox` and `razorpay-test` profiles together.

| Package under `in.byw.order.creation` | Responsibility |
| --- | --- |
| `domain` | Validate the request, pricing and consents. Decide whether a locked order can expose checkout based on its status, revision and expiry. |
| `application` | Reserve the key, check eligibility, compare the latest quote, protect details, calculate commission and coordinate Payment. Define the storage, client, encryption and logging interfaces. |
| `adapter.web` | Check headers and body size, decode JSON and return success or conflict metadata. The shared exception handler maps application failures to HTTP. |
| `adapter.persistence` | Reserve the key, lock and insert the order, then finalize a committed order in a separate transaction. |
| `adapter.http` | Call Contributor and Payment with scoped keys. The Payment request contains the financial snapshot and identifiers only. |
| `configuration` | Connect Spring beans to the application, including field encryption and structured logging. |

A duplicate key stops before any network request. Payment creation starts after the order commits. An ambiguous timeout leaves that order available for recovery. The client never automatically repeats payment creation.

## Payment events

[OAPI09](../../DETAILED_PROJECT_DOCS/api/order/OAPI09_PAYMENT_EVENTS.md) uses the Payment-only route `POST /internal/v1/orders/payment-events` with `PAYMENT_TO_ORDER_KEY` and the shared internal caller budget. `events.domain.PaymentEvent` validates typed evidence and arithmetic. `events.adapter.web.PaymentEventCodec` handles strict JSON, UTC representation, canonical field order and SHA-256. Changing the serialization can break deduplication. Run `PaymentEventCodecTest` against both fixed hashes when editing the codec.

The controller caps the body at 4 KiB. PaymentEventService checks the association, revision, accepted ID, timestamps and financial snapshot. A missing association or conflicting revision can require a Payment read. The first transaction rolls back before that request and the second locks and validates again.

The order lock, processed event insert, order update, audit trigger and first consented notification job share a transaction. Duplicate delivery with the same fingerprint returns 200. Reuse with different evidence returns 409. A definitive failure may reopen an unexpired pending order. A verified capture can complete an expired order. A completed order keeps its original accepted payment and completion time.

## Status and retry

Run the Order service with the sandbox Maven profile and both Spring profiles `sandbox,razorpay-test`. Apply Flyway through V5 before starting it. The lifecycle application services depend on Java interfaces for persistence and remote calls. The existing OrderClients adapter handles scoped HTTP requests. LifecycleRepository runs short PostgreSQL transactions with a three-second statement timeout and two-second lock timeout.

| Route | Behaviour |
| --- | --- |
| [GET /api/v1/orders/{orderId}](../../DETAILED_PROJECT_DOCS/api/order/OAPI04_ORDER_STATUS.md) | Returns ORDER_FETCHED with public pricing only. Successful orders use the local receipt. Otherwise read Payment and reread Order once. Stale or unavailable evidence yields UNKNOWN. Invalid evidence yields 502. Remote success alone cannot issue a receipt. |
| [POST /api/v1/orders/{orderId}/retry](../../DETAILED_PROJECT_DOCS/api/order/OAPI05_PAYMENT_RETRY.md) | Requires an explicit UUIDv4 Idempotency-Key. Returns PAYMENT_RETRY_READY or ORDER_ALREADY_PAID on 200 and PAYMENT_RETRY_PROCESSING on 202. Both public routes reject bodies and query strings. |

Status allows 30 reads per minute per order and remote address. Retry allows five requests per minute per order. Both use a local bounded token bucket with burst five, ten-minute idle expiry and 100,000 keys. Ingress must enforce the documented IP limits and provide a trusted client address. The application ignores untrusted forwarding headers.

Retry verifies the original account with Contributor and requires authoritative retry permission from Payment. Order locks the reservation before the order, checks the version and commits the association before sending a single authorization. The internal key is the durable reservation ID. Payment receives the original pricing, contributorId, lastAppliedPaymentRevision and expiresAt under the existing order ID. A replacement account requires a new order. V5 adds a unique index for one processing retry per order plus indexes for the recovery scans. No financial records are rewritten by the migration.

## Recovery

Every minute RecoveryScheduler scans up to 50 reservations older than five minutes and 100 overdue orders. Each scan resumes by UUID and yields after 15 seconds between items. Reservation version checks protect against competing workers. Before association a stale reservation can safely fail. After association recovery only reads Payment. Retry recovery requires both the exact operation and the aggregate. Missing evidence leaves the reservation unresolved. No worker repeats a payment mutation. The original retry key can be resubmitted to resolve an uncertain operation.

Use structured logs and the `order.lifecycle.steps` metric to follow recovery. Unresolved reservation ages of 15 minutes, 60 minutes and 24 hours emit warning, high and critical signals. Verify the Payment operation and arrange redelivery of the original event when necessary. Never manufacture event IDs, issue a fresh charge to resolve uncertainty or mark an order paid manually. The expiry worker defers unresolved attempts. Only an accepted capture event can issue the local receipt. External alert routing and WhatsApp delivery are separate dependencies.

## Following a request

Read the JSON console output and filter on the response's `X-Request-ID` using the `requestId` field. Follow `layer`, `operation` and `step`. The final HTTP event includes the route template, status and duration in milliseconds. Sandbox defaults to DEBUG. Set `ORDER_LOG_LEVEL=INFO` for fewer details.

## Tests

CI compiles the core packages against Java 21 with only `java.base` to catch accidental framework and adapter dependencies. Run `mvn clean verify` in this directory for unit and web tests. The PostgreSQL job in [checks.yml](../../.github/workflows/checks.yml) runs `CatalogueRepositoryIT`, `HistoryRepositoryIT`, `OrderCreationIT`, `LifecycleIT` and `OrderFlowIT` against a fresh migrated database with the sandbox fixtures. Order creation tests write data. Use a disposable database.

## Payment account binding

The [payment account amendment](../../md/CONTRIBUTOR_PAYMENT_ACCOUNT.md) governs eligibility. Order looks up the username before pricing and rechecks the contributor ID after pricing. A missing, ineligible or changed destination stops creation before contacting Payment. Both reads happen outside the database transaction.

V4 requires a UUIDv4 payment_account_id on insert and prevents changing it. Existing orders retain null when the original destination is unknown. This logical reference has no foreign key across services. Payment creation reads paymentAccountId from the saved order. Payment still needs to accept and store it. Checkout and retry revalidate the original account and require a new order if it changed. Captured payments still require reconciliation.

## Private transaction history

Contributor calls GET /internal/v1/contributors/{contributorId}/transactions with optional limit (1–100, default 20) and cursor, or appends /{orderId} for detail. Use CONTRIBUTOR_TO_ORDER_KEY in X-Internal-API-Key and a UUIDv4 X-Request-ID. ORDER_CURSOR_HMAC_KEY protects pagination cursors. Invalid cursors return 400. Unknown, unsuccessful and other contributors' orders return 404 on detail.

The history web adapter passes requests to HistoryService. HistoryRepository filters by owner and success, and projects only consented encrypted fields. The service validates the result and removes the extra pagination row before decryption outside the transaction. Structured logs use requestId. Loopback management defaults to port 9082 (ORDER_MANAGEMENT_PORT). Inspect order.history.steps, order.history.db and order.history.db.errors under /actuator/metrics.


OrderFlowIT exercises the Spring controllers and real PostgreSQL with loopback HTTP fixtures for Contributor and Payment. LifecycleIT covers concurrency, stale revisions, failed writes, same-key recovery and late captures. To run this suite, set ORDER_TEST_CLUSTER=disposable-ci, ORDER_TEST_JDBC_URL and ORDER_TEST_PASSWORD for an isolated database with the CI fixtures and roles. Use the same migration and runtime test password as the CI job.

```sh
mvn -B -Psandbox -Dtest=OrderFlowIT,LifecycleIT,OrderCreationIT,CatalogueRepositoryIT,HistoryRepositoryIT clean package
```

## WhatsApp acknowledgement (T048)

Order owns acknowledgement jobs under O05 and OAPI09. The payment event transaction already enqueues at most one row per successful order with separate WhatsApp consent and a phone. The feature adds no API or schema changes. The worker is disabled by default. Existing eligible orders continue to queue while the worker is off.

- `whatsapp/application` defines the storage and sender ports. WhatsAppService checks eligibility on every attempt, decrypts only the phone with the original order ID and phone purpose, and applies the retry policy.
- `whatsapp/adapter/persistence` claims one due job with SKIP LOCKED using the sandbox data source's default auto-commit. The connection closes before the eligibility read, decryption and HTTP call. Job ID, version, state and lease fence completion.
- `whatsapp/adapter/http` implements an optional Meta Cloud API sender. [Meta template message contract](https://www.postman.com/meta/whatsapp-business-platform/request/o65u5m5/send-message-template-text). Only the recipient and total paid in INR are used as order-specific data. No name, note, financial account, or order URL is forwarded.
- `whatsapp/configuration` wires Spring scheduling, the injected clock, encryption, structured steps and the `order.whatsapp.steps` metric. No raw payloads, phone numbers, message IDs, tokens or provider exceptions belong in logs.

### Test configuration

Use only a disposable sandbox with test orders, the sandbox and razorpay-test profiles, a Meta test sender and an authorized test recipient. Check all pending jobs before enabling because they become eligible for dispatch immediately. A sandbox Spring profile cannot itself identify a live Meta token. Keep the worker off on shared or production databases.

Set these values privately on Order Service. Restart after changes.

| Variable | Value |
|---|---|
| WHATSAPP_ENABLED | false by default. Set true only for an explicit provider test |
| WHATSAPP_GRAPH_VERSION | Supported version for your Meta app including the v prefix |
| WHATSAPP_PHONE_NUMBER_ID | Numeric test sender phone number ID |
| WHATSAPP_ACCESS_TOKEN | Secret test credential with WhatsApp messaging permission |
| WHATSAPP_TEMPLATE | Approved acknowledgement template name |
| WHATSAPP_LANGUAGE | Exact locale approved for the template |
| WHATSAPP_MAX_ATTEMPTS | 3 by default, range 1–3 |
| WHATSAPP_RETRY_DELAYS | 1m,5m |
| WHATSAPP_PROCESSING_TIMEOUT | 60s default, minimum 10s |
| WHATSAPP_POLL_INTERVAL | 2s fixed delay, one job per poll |

The template must have exactly one positional body text parameter for the total paid, including applicable charges. Suggested wording for approval is “Thank you for your appreciation through ARSR. Your payment of INR {{1}} was successful.” Template approval, provider selection (OPEN-09), test account setup and outbound HTTPS connectivity to graph.facebook.com from Order are external dependencies. The proposed private AWS subnet will require an authorized outbound path. No public ingress is required for sending.

SENT means provider acceptance with a message ID. Optional signed delivery callbacks are recorded independently under [WhatsApp recovery and delivery](../../md/WHATSAPP_DELIVERY.md). Explicit structured throttling or connection setup failure can retry. Permanent rejection, invalid ciphertext, lost consent and exhaustion stop the job as FAILED. An ambiguous response, timeout after submission, or expired lease results in UNKNOWN. Investigate with the provider before considering any manual recovery. Never reset UNKNOWN automatically. Notification failure never changes a successful order.

Tests use deterministic sender fixtures, a loopback HTTP server and disposable PostgreSQL. The existing LifecycleIT command above includes the worker concurrency, lease, consent and encryption checks. Keep WHATSAPP_ENABLED unset for regression tests.
