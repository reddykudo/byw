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

[OAPI09](../../DETAILED_PROJECT_DOCS/api/order/OAPI09_PAYMENT_EVENTS.md) currently covers the T035 codec. `events.domain.PaymentEvent` validates typed evidence and arithmetic. `events.adapter.web.PaymentEventCodec` handles strict JSON, UTC representation, canonical field order and SHA-256. Changing the serialization can break deduplication. Run `PaymentEventCodecTest` against both fixed hashes when editing the codec.

Event ingestion, reconciliation and atomic state changes remain T036 and T037. The codec alone does not expose an endpoint.

## Following a request

Read the JSON console output and filter on the response's `X-Request-ID` using the `requestId` field. Follow `layer`, `operation` and `step`. The final HTTP event includes the route template, status and duration in milliseconds. Sandbox defaults to DEBUG. Set `ORDER_LOG_LEVEL=INFO` for fewer details.

## Tests

CI compiles the core packages against Java 21 with only `java.base` to catch accidental framework and adapter dependencies. Run `mvn clean verify` in this directory for unit and web tests. The PostgreSQL job in [checks.yml](../../.github/workflows/checks.yml) runs `CatalogueRepositoryIT` and `OrderCreationIT` against a fresh migrated database with the sandbox fixtures. Order creation tests write data. Use a disposable database.
