# Payment sandbox

Run the Payment commands below from this directory. Only the Payment process should have access to provider secrets. Keep its working directory here so Spring finds the private configuration.

## Local credentials

The ignored file `.env.razorpay-test.properties` is outside the classpath. Set owner-only permissions (0600). It holds `RAZORPAY_KEY_ID` and `RAZORPAY_KEY_SECRET`. Configure `RAZORPAY_WEBHOOK_SECRET` separately using the value for the test webhook. Never copy these values to the frontend, project-wide environment, Docker image, logs or test fixtures. Rotate any API secret shared in chat before using a shared sandbox.

The Spring profiles `sandbox,razorpay-test` together load the private file. The adapter rejects non-test key IDs and production profiles. The API key secret authenticates checkout signatures. Webhook authentication uses the unparsed request bytes and the independent webhook secret. If the latter is absent, webhook verification fails closed.

## Local checks

With JDK 21 and Maven available, run the following individually.

- `mvn verify` runs the offline-compatible service tests when dependencies are cached.
- `mvn -Dtest=LocalCredentialsIT test` checks the local file, active profiles and outbound authentication using a simulated HTTP client. Avoid shell overrides for the credentials during this check.
- `mvn -Dtest=RazorpayAuthenticationIT -Drazorpay.test.auth=true test` explicitly uses the [read-only orders API](https://razorpay.com/docs/api/orders/fetch-all/) with a test key and discards the response. It requires external HTTPS access. It does not create an order, verify a purchase or exercise webhooks.

## Opt-in unpaid order test

Use a freshly migrated disposable payment_db on loopback with PAYMENT_TEST_JDBC_URL, PAYMENT_TEST_PASSWORD (payment_runtime) and PAYMENT_TEST_CLUSTER=disposable-ci. Keep provider credentials in the private sandbox file. Run only when you intend to create one new unpaid Razorpay Test Mode order per invocation.

```sh
mvn -B -Psandbox -Dtest=RazorpayOrderIT -Drazorpay.test.create=true test
```

The test uses Spring MVC, PostgreSQL and the Test Mode adapter. It fetches the order and its payment list, submits a conflicting local account reference and checks for a single creation attempt. An ambiguous create requires reconciliation before any further run. No checkout, capture or webhook delivery occurs.

## Sandbox service prerequisites

The Maven profile `-Psandbox` adds the JDBC runtime. Provision the isolated database and run Flyway with the migration role before starting the service. Configure `PAYMENT_DB_URL`, `PAYMENT_DB_PASSWORD`, `ORDER_TO_PAYMENT_KEY`, `CONTRIBUTOR_TO_PAYMENT_KEY`, `GATEWAY_FEE_BPS` and `GATEWAY_TAX_BPS` for the Payment process. Keep those internal keys distinct. Rates are sandbox configuration, never a Razorpay quote.

Build with `mvn -Psandbox -DskipTests package` after checking the regular build. Start the local loopback service with `java -jar target/payment-service-0.1.0-SNAPSHOT.jar --spring.profiles.active=sandbox,razorpay-test`. Order also needs both profiles to initiate sandbox checkout. It has no access to the Payment configuration file. Contributor uses its sandbox profile and a verified active payment account.

## Current limitations

This is a development integration. Keep checkout and webhook ingress private until the provider timing and external delivery checks below are resolved. A signed callback or stored notification alone cannot establish success. A lost order creation response requires reconciliation. Never repeat a provider create to discover whether it succeeded.

Provider references include [order creation](https://razorpay.com/docs/api/orders/create/), [fetch payment](https://razorpay.com/docs/api/payments/fetch-with-id/), [checkout signatures](https://razorpay.com/docs/payments/payment-gateway/web-integration/standard/integration-steps/) and [webhook validation](https://razorpay.com/docs/webhooks/validate-test/).

## Webhook processing

Set `PAYMENT_WEBHOOK_CLOCK_SKEW_SECONDS=2` in the Payment process environment (AWS `/etc/byw/payment.env`) and restart `byw@payment` after deploying the updated JAR. The sandbox Razorpay worker accepts whole seconds from 0 to 30 and rejects invalid configuration at startup. Zero restores the strict receipt cutoff. This setting only affects signed payment.captured and payment.failed fallback timestamps. The original signed second is preserved. If processing runs before that second, normal retry can confirm it later. Pending events use the new limit on retry against their original receipt time. Exhausted events require operator review. Never edit financial records or resubmit a payment to clear a hold.

The sandbox worker checks the inbox every five seconds by default (`WEBHOOK_SCHEDULER_INTERVAL`). It leaves events queued when no payment evidence handler is registered. When the handler is available, claims expire after 60 seconds and verified effects must commit together with the processed marker. Failed delivery or unavailable evidence never establishes payment failure. After six unsuccessful attempts, the event requires Operator review.

### Payment evidence

With both sandbox profiles enabled, the worker verifies the order and payment through Razorpay. The approved business timestamp policy below applies when the payment API omits exact terminal times. Missing evidence keeps the payment pending. Webhook processing retries up to six times before operator review. Extra and mismatched captures are recorded separately with no Contributor entitlement.

The handler queues Order notifications in the same transaction as acceptance. Delivery and receipt confirmation are still pending. An outbox row alone does not imply that Order has confirmed the payment.

### Capture ledger
Write each header and its entries in one top-level PostgreSQL transaction, without a savepoint around header creation. V5 checks the inserting transaction and validates the set at commit. Corrections append signed changes to verified charges under the payment order lock. A stale webhook claim must fetch fresh evidence. Changes to fees alone leave earnings, payment revision and success delivery unchanged.

For Razorpay INR captures, store GST separately and subtract it from the inclusive fee. Missing values stay unknown. Only an explicit provider zero establishes zero cost. Foreign currency fee mapping remains unverified.

## Checkout, recovery and delivery

Apply V6 and V7 with Flyway before startup. V7 adds discovery scheduling, a claim generation, pending verification and missing-time holds, and the revisions at which failure was confirmed or checkout was reauthorized. These fields belong to the Payment database only. Apply the same migrations to a disposable database for tests. Do not edit an applied migration.

Set ORDER_BASE_URL to the private Order Service origin and PAYMENT_TO_ORDER_KEY to its dedicated incoming Payment credential. Without the URL the outbox stays queued. The Order process uses ORDER_TO_PAYMENT_KEY for the opposite direction. Never forward these keys through the browser. Use a separate RAZORPAY_WEBHOOK_SECRET for raw webhook verification. Production operation remains disabled.

| Route | Contract |
| --- | --- |
| POST /api/v1/payments/verify | JSON orderId, providerOrderId, providerPaymentId, providerSignature. Maximum 4096 bytes and five checks per order per minute. Invalid signatures return 400. A signed callback queues discovery before fetching evidence. PAYMENT_VERIFIED requires the same accepted capture. A durable pending check returns 202 PAYMENT_VERIFICATION_PENDING. |
| POST /api/v1/webhooks/razorpay | Exact raw signed bytes, X-Razorpay-Signature and optional X-Razorpay-Event-Id. A 200 acknowledgement covers durable receipt of a supported event. The worker independently retrieves provider evidence. |
| GET /internal/v1/payments/orders/by-order/{orderId} | Order key only. PAYMENT_ORDER_FETCHED returns association, immutable pricing and expiry, revision, state, retryAllowed, checkout and acceptedPayment. No provider mutation or network read. |
| POST /internal/v1/payments/orders/by-order/{orderId}/retry | Order key and permanent retry reservation UUID as Idempotency-Key. Supply contributorId, pricing, lastAppliedPaymentRevision and expiresAt. Reject stale or unsafe requests with 409. Return PAYMENT_ALREADY_SUCCESSFUL for an accepted capture. |
| GET /internal/v1/payments/retry-operations/{retryOperationId} | Order key only. Exact operation returns retryOperationId, orderId, paymentOrderId and operationStatus. A 404 does not authorize a new operation. |

Provider order reuse is off by default. PAYMENT_SANDBOX_REUSE=true enables the test path only for a confirmed failed revision, a fresh provider list with only matching failures, an unexpired bound account and an unchanged locked snapshot. Order checks eligibility independently. Authorization advances the payment revision and completes the key atomically without creating another provider order. Verify provider reuse behaviour before enabling it outside fixtures.

The discovery worker checks existing orders and can resolve a lost create by exact unique receipt, amount and currency. Empty, multiple or mismatched results never authorize another create. Signed callbacks, webhooks and discovery use the same capture transaction. Missing verified capture or failure time keeps the payment pending and suppresses checkout. Payment creation time, webhook delivery time and local observation time cannot substitute for the missing evidence. The present Razorpay adapter cannot provide those event times. A provider-backed paid receipt therefore remains blocked. Distinct verified unexpected captures follow the existing investigation and ledger path.

Order delivery posts the original event to /internal/v1/orders/payment-events outside the claim transaction. Acknowledgements must match event ID, order ID, success code and duplicate flag. Claims expire after 60 seconds. Temporary errors and invalid acknowledgements retry the same event with jitter up to ten attempts. Inspect FAILED outbox rows before any operator replay.

## Frontend and ingress

Set VITE_SANDBOX_CHECKOUT=true at Vite build time only for sandbox tests. The order route /orders/{orderId} reloads authoritative status. Only a successful Order response with a receipt shows payment success. No secret belongs in a Vite variable.

The Worker expects a PAYMENT private service binding targeting port 8083. The binding has not been provisioned. Configure the test tunnel and ingress rate limits before enabling external callbacks. Expose only the two public POST routes. Forward webhook bytes unchanged. Missing bindings fail closed. Keep all internal routes private.

## Local flow tests

Run PaymentFlowIT using the sandbox Maven profile and PAYMENT_TEST_CLUSTER=disposable-ci, PAYMENT_TEST_JDBC_URL and PAYMENT_TEST_PASSWORD. It uses simulated provider evidence and a loopback acknowledgement server. Run WebhookJobsIT first on an empty queue.

For OrderPaymentIT, use freshly migrated disposable order_db and payment_db and seed the Order catalogue as in CI. Build the sandbox Order jar first. Supply ORDER_TEST_CLUSTER=disposable-ci, ORDER_TEST_JDBC_URL and ORDER_TEST_PASSWORD as well as the Payment test variables. Keep loopback port 58282 free. Run from services/payment_processing.

```sh
ORDER_PAYMENT_E2E=disposable-ci mvn -B -Psandbox -Dtest=OrderPaymentIT test
```

The test starts a local Order process and Payment HTTP server, injects Contributor and provider fixtures, and checks that the receipt appears only after delivery. It does not contact Razorpay.

## Contributor earnings

Flyway V8 adds an index for accepted-attempt ledger reads. Use the sandbox profile and the same dedicated CONTRIBUTOR_TO_PAYMENT_KEY on Contributor and Payment. Set PAYMENT_BASE_URL on Contributor to Payment's private origin. Neither summary endpoint belongs on public ingress.

- GET /internal/v1/contributors/{contributorId}/financial-summary returns FINANCIAL_SUMMARY_FETCHED with currency, transactionCount, grossAppreciationInPaise, platformCommissionInPaise and netEarningsInPaise. Omit both time bounds for lifetime totals or supply periodStart and periodEnd as UTC timestamps ending in Z. The window includes the start and excludes the end. Contributor calculates the current calendar month in Asia/Kolkata.
- POST /internal/v1/contributors/{contributorId}/transactions/financial-summary accepts JSON with an orderIds array of 1–100 distinct canonical UUIDv4 values within 8192 bytes. TRANSACTION_FINANCIAL_SUMMARY_FETCHED contains INR currency and transactions in request order. Each row has orderId and the three signed amounts. Missing, unaccepted or unowned orders fail the whole batch with a generic 404.

Both queries use one PostgreSQL statement and a three-second SQL timeout. Count each accepted capture once. Sum signed commission and entitlement entries for PAYMENT_CAPTURE, REFUND, CHARGEBACK and FINANCIAL_CORRECTION. Gross equals commission plus entitlement. Gateway components and unexpected captures do not contribute. Adjustments belong to the original capture period in this sandbox implementation. Confirm period attribution before live accounting. Earnings do not indicate a payout.

Contributor returns the original appreciation separately from adjusted financials. If Order confirms ownership but Payment cannot supply all rows, Contributor returns 502. Missing or unowned Order detail remains 404. No partial, invented or zero-filled transaction values are returned.

### Verification

Run FinancialSummaryIT using the disposable Payment settings above. For the cross-service FinancialHistoryIT, first run OrderPaymentIT on empty migrated databases. Restart the sandbox Order and Payment jars against those databases with distinct scoped keys. Use the same Order privacy fixture settings as OrderPaymentIT. Configure Contributor with those loopback origins and matching keys, a freshly migrated contributor_db and the existing Contributor test settings. Set HISTORY_TEST_CLUSTER=disposable-ci and supply HISTORY_TEST_CONTRIBUTOR_ID and HISTORY_TEST_ORDER_ID from the single successful fixture. Run mvn -B -Psandbox -Dtest=FinancialHistoryIT test in contributor_service during the same India calendar month. The test inserts local Contributor identities and uses mock sessions with real HTTP calls to Order and Payment.

## Architecture and diagnostics

Run `bash scripts/check-core.sh` with JDK 21. This compiles pricing, creation, status and retry, summary, attempt decisions and provider contracts using only java.base. Spring configuration wires the implementations. HTTP errors are mapped in ApiExceptionHandler. PaymentStore holds the row lock while the service rechecks retry eligibility. OrderDelivery delegates HTTP acknowledgement checks to OrderEventClient. Recovery and evidence processing still share a JDBC transaction for atomic ledger and outbox writes.

The default management listener is loopback only on port 9083. Keep it outside public routes. Inspect locally with the following commands.

```sh
curl -fsS http://127.0.0.1:9083/actuator/health
curl -fsS http://127.0.0.1:9083/actuator/metrics/payment.operation
curl -fsS 'http://127.0.0.1:9083/actuator/metrics/payment.queue.backlog?tag=queue:outbox'
```

Set `PAYMENT_LOG_LEVEL=DEBUG` to trace calls across Spring beans. JSON console logs include request correlation where available. Operation timers use layer, operation and outcome. A returned operation may still report an unknown payment outcome. Use the HTTP status and payment creation status for business results.

With sandbox and razorpay-test active, the queue sampler runs every 30 seconds after the worker start delay. The webhook and outbox gauges report pending plus processing rows, oldest outstanding age in seconds and failed rows separately. Missing samples produce NaN. Scraping metrics does not query PostgreSQL.

## Event timing and incident response

Apply Flyway V9 before running this version. The V7 order flag cannot identify which payment needs verification. V9 adds payment_event_time_holds keyed by payment order, provider payment ID and expected status. This local table stores the first observation time and optional resolution time. Neither timestamp is financial evidence. There is no new HTTP endpoint.

A missing capture or failure timestamp records a hold under the payment order lock. Checkout and retry remain unavailable. A verified failure resolves its own failure hold only. An accepted late capture resolves both hold types for that payment. A different payment's failure, a stale observation or an empty provider list cannot remove a hold. Existing V7 flags stay in place for review because the original identity cannot be inferred. Successful orders remain successful.

RecoveryService fetches evidence before DiscoveryRepository locks the aggregate and rechecks the discovery and payment revisions. The shared PaymentEvidenceWriter uses the existing transaction. Retry checks the exact set of failed provider IDs and revalidates the locked order after the network call.

### Local operator check

Run from the Payment directory with local PostgreSQL credentials supplied through the normal PostgreSQL client configuration. The query returns only aggregate counts. A query error means the status is unknown.

```sh
psql -X -v ON_ERROR_STOP=1 -h 127.0.0.1 -U payment_runtime -d payment_db -f scripts/incident-check.sql
curl -fsS 'http://127.0.0.1:9083/actuator/metrics/payment.queue.oldest.seconds?tag=queue:event_time'
```

| Signal | Operator action |
| --- | --- |
| AMBIGUOUS_CREATION | Check provider receipt, amount and currency. Allow discovery to associate a unique result. Never repeat create to probe for an order. |
| UNVERIFIED_EVENT_TIME or LEGACY_TIMING_HOLD | Keep checkout on hold. Check the provider evidence and correlation logs. Escalate missing evidence to the provider. Never substitute creation time, webhook receipt time or local time. |
| WEBHOOK_FAILED or OUTBOX_FAILED | Check the error code and worker logs. Confirm scoped credentials, connectivity and acknowledgement IDs. Preserve the event and escalate exhausted retries for reviewed recovery. |
| Expired lease | Check worker health and database connectivity. Observe the next lease recovery cycle before intervening. |
| UNEXPECTED_CAPTURE_HISTORY | Compare historical totals with the previous check. Investigate every new occurrence against the accepted capture and ledger. Preserve history and avoid duplicate entitlement. |

The check lists historical unexpected captures even after investigation. It does not page an operator. Assign an owner and configure external alerts before enabling shared checkout.

### Local monitoring probe

Run from the Payment directory with V9 applied. Supply the runtime password through a private libpq password file. The probe never prompts for it.

```sh
PGHOST=127.0.0.1 PGUSER=payment_runtime PGDATABASE=payment_db bash scripts/check-alerts.sh
```

The command runs once and emits structured counts. Exit 0 indicates no findings, 1 requests review and 2 indicates an unavailable check. Historical unexpected captures continue to produce review results. Run the underlying SQL interactively to diagnose database errors. No external destination or background scheduler is configured.

The [payment fetch reference](https://razorpay.com/docs/api/payments/fetch-with-id/) and [webhook examples](https://razorpay.com/docs/webhooks/payments/) do not establish exact capture or failure instants for this integration. Payment creation time alone always leaves the timing hold in place.

## Approved business timestamp policy

For sandbox receipts, financial reporting and Order events, use the signed top-level Razorpay event creation time as the business timestamp when the payment API omits the terminal instant. This records when Razorpay generated the event. It can differ from the exact banking transition, including near a reporting cutoff.

1. Verify the webhook signature on the raw bytes. Store only allowlisted data including optional eventCreatedAtSeconds in webhook_events.payload. Legacy inbox records without that field stay unchanged on redelivery.
2. Fetch the payment and order independently. Check both IDs, the receipt and the local order amount and currency. Require the signed amount, currency and status to agree with the fetched payment. Only payment.captured can supply capturedAt and only payment.failed can supply failedAt. A later capture cannot inherit a failed event's timestamp.
3. Use positive whole Unix seconds from the envelope. Allow a signed terminal event to lead original inbox receipt by at most `PAYMENT_WEBHOOK_CLOCK_SKEW_SECONDS` (default 2, inclusive). Reject times preceding local order creation or later than processing time. This can leave an event in the same second as order creation on hold if the provider timestamp has lower precision. Never round forward or substitute receipt time, nested payment creation time, callback time, payment.authorized or order.paid.
4. A direct verified provider timestamp takes precedence. The terminal payment_events row stores occurred_at and event_details.timeSource as SIGNED_WEBHOOK_EVENT or PROVIDER_API. Existing ledger and outbox transactions use the chosen instant. No schema change is needed.
5. A failure alone never authorizes retry. Complete discovery must match the exact persisted failures with verified times and no outstanding holds. Explicit retry repeats the provider check and revalidates under lock. The sandbox reuse switch remains disabled by default.

## Temporary webhook delivery test

Use a disposable sandbox with dummy records. Add a distinct RAZORPAY_WEBHOOK_SECRET to the private local properties file before starting Payment. From the repository root run the following commands in separate terminals.

```sh
node infra/sandbox/razorpay-relay.mjs
cloudflared tunnel --no-autoupdate --url http://127.0.0.1:58284
```

In Razorpay Test Mode configure the generated HTTPS hostname with the path `/api/v1/webhooks/razorpay`, the matching secret and the payment.captured and payment.failed events. Configure delivery before checkout. Keep the tunnel pointed only at the relay. The relay forwards raw POST bytes and allowlisted headers to loopback Payment port 8083. Payment verifies the signature before processing.

Check for a processed inbox event, resolved timing hold, one accepted capture, ledger transaction, acknowledged outbox and Order receipt. A captured provider status with a 202 callback alone cannot release the hold. For a missed event use provider-supported redelivery if available. Never synthesize a provider delivery or repeat a payment on the same order. Disable the temporary webhook in Test Mode and stop both processes after testing.
