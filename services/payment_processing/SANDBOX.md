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

## Sandbox service prerequisites

The Maven profile `-Psandbox` adds the JDBC runtime. Provision the isolated database and run Flyway with the migration role before starting the service. Configure `PAYMENT_DB_URL`, `PAYMENT_DB_PASSWORD`, `ORDER_TO_PAYMENT_KEY`, `CONTRIBUTOR_TO_PAYMENT_KEY`, `GATEWAY_FEE_BPS` and `GATEWAY_TAX_BPS` for the Payment process. Keep those internal keys distinct. Rates are sandbox configuration, never a Razorpay quote.

Build with `mvn -Psandbox -DskipTests package` after checking the regular build. Start the local loopback service with `java -jar target/payment-service-0.1.0-SNAPSHOT.jar --spring.profiles.active=sandbox,razorpay-test`. Order also needs both profiles to initiate sandbox checkout. It has no access to the Payment configuration file. Contributor uses its own sandbox profile and explicit fixture allowlist.

## Current limitations

This is a development integration. Keep checkout and webhook ingress private while the database, status recovery, provider timestamp semantics, capture ledger, event delivery and browser verification remain unverified. A signed callback or stored notification alone cannot establish success. A lost order creation response requires reconciliation. Never repeat a provider create to discover whether it succeeded.

Provider references include [order creation](https://razorpay.com/docs/api/orders/create/), [fetch payment](https://razorpay.com/docs/api/payments/fetch-with-id/), [checkout signatures](https://razorpay.com/docs/payments/payment-gateway/web-integration/standard/integration-steps/) and [webhook validation](https://razorpay.com/docs/webhooks/validate-test/).

## Webhook processing

The sandbox worker checks the inbox every five seconds by default (`WEBHOOK_SCHEDULER_INTERVAL`). It leaves events queued when no payment evidence handler is registered. When the handler is available, claims expire after 60 seconds and verified effects must commit together with the processed marker. Failed delivery or unavailable evidence never establishes payment failure. After six unsuccessful attempts, the event requires Operator review.

### Payment evidence

With both sandbox profiles enabled, the worker uses the payment attempt handler. A newly accepted capture requires a verified provider capture time and matching order, currency and amount. The current Razorpay adapter supplies neither a verified capture time nor a verified failure time. Matching captures and failure notifications without these timestamps stay in the inbox for bounded retry and then Operator review (`MISSING_EVENT_TIME`). Do not substitute provider creation time, receipt time or the local clock. Extra and mismatched captures are recorded separately with no Contributor entitlement.

The handler queues Order notifications in the same transaction as acceptance. Delivery and receipt confirmation are still pending. An outbox row alone does not imply that Order has confirmed the payment.

### Capture ledger
Write each header and its entries in one top-level PostgreSQL transaction, without a savepoint around header creation. V5 checks the inserting transaction and validates the set at commit. Corrections append signed changes to verified charges under the payment order lock. A stale webhook claim must fetch fresh evidence. Changes to fees alone leave earnings, payment revision and success delivery unchanged.

For Razorpay INR captures, store GST separately and subtract it from the inclusive fee. Missing values stay unknown. Only an explicit provider zero establishes zero cost. Foreign currency fee mapping remains unverified.
