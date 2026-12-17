# Contributor service boundaries

The API contracts live under `DETAILED_PROJECT_DOCS/api/contributor`. This guide describes the implementation. The service keeps the features `auth`, `profile`, `history`, `paymentaccount` and `eligibility` together with their own layers.

| Package within a feature | Responsibility |
| --- | --- |
| `domain` | Pure rules such as password screening, lockout decisions, social link validation and balanced paise totals |
| `application` | Use cases, typed commands and results, and interfaces for external work |
| `adapter.web` | HTTP binding, multipart parsing, servlet sessions, CSRF and response envelopes |
| `adapter.persistence` | SQL, row locks, encrypted fields, lookup hashes and row mapping |
| `adapter.http`, `adapter.crypto`, `adapter.storage` | Order and Payment requests, Argon2 and image storage respectively |
| `configuration` | Spring bean wiring and environment configuration |

Shared rules live in `domain`. Shared application types include deadlines, failures, transactions and a restricted set of contributor events. The `infrastructure` package implements transaction callbacks and logging. The `privacy` package provides cryptography for persistence. The `api` package handles the shared HTTP contract. Micrometer instrumentation runs at Spring bean boundaries.

## Examples

- Login locks the credential row, evaluates the domain policy with the injected clock and records the outcome. A wrong password returns a denial from the transaction so the counter commits before authentication fails. The credential adapter owns the HMAC lookup. The password change operation updates the hash and revokes sessions atomically.
- A profile patch becomes a `ProfileUpdate` before entering the use case. The service coordinates the lock, field changes and image rollback. The repository owns database encryption and decryption. The application receives no SQL or key configuration.
- History reads Order first and checks the returned IDs before requesting Payment. Both clients implement application interfaces. Transport failures become application failures. The HTTP exception handler maps them to the public response contract.
- Sandbox eligibility configuration rejects incompatible profiles and provider credentials. One local read selects the contributor and active or latest payment account. The service derives eligibility from their states.
- The [payment account amendment](../../md/CONTRIBUTOR_PAYMENT_ACCOUNT.md) supersedes the eligibility stub. A contributor submits encrypted details. Only a separately authorized operator can verify and activate an account. The service locks the contributor before every replacement and records the change in the same transaction.

## Compiling the boundaries

From `services/contributor_service`, run `sh scripts/compile-core.sh`. The first Java 21 compiler invocation sees only domain sources and `java.base`. The second adds the application sources and compiled domain classes. Each run uses a fresh directory under `target`. An import of Spring, a servlet class, an adapter or a database library in either inner layer fails compilation.

Run `mvn -Psandbox -DskipTests clean test-compile` to compile the full application and test sources. These commands do not execute tests.

## Reading contributor logs

The sandbox defaults to DEBUG. Other profiles default to INFO. Set `CONTRIBUTOR_LOG_LEVEL=INFO` for fewer events or `CONTRIBUTOR_LOG_LEVEL=DEBUG` for step-by-step diagnostics. This setting applies only to `in.byw.contributor`. Framework, HTTP wire and JDBC bind logging retain their own settings.

Filter JSON logs by `requestId`. DEBUG shows operation starts, policy checks and exception class names. INFO shows operation completion, domain validation, transaction completion and the final HTTP status. HTTP 5xx completions use ERROR. A method returning normally can still produce a denial. Use the HTTP status for the request result and `transaction_completed` for commit or rollback.

The aspect observes calls through Spring beans. Private methods and self-invocations are represented by their enclosing operation. Domain policies report through the application event interface. The request filter, privacy operations, internal access checks and upstream transport log directly. Keep arguments, results, exception messages, raw URLs, headers, credentials, IDs other than request IDs and SQL values out of log fields.

Controllers and repositories also log named checkpoints directly. For example, `login_request_received` precedes CSRF validation and `login_session_created` follows successful session creation. Repository completion means the SQL operation returned. Use the separate transaction outcome to confirm commit. Application services emit typed `ContributorEvents` through `ContributorEventLogger` so the core compiles without SLF4J.

### Structured fields

Contributor log calls use SLF4J key-value pairs. Filter on `requestId` for the complete request, then use `layer`, `operation` and `step` to locate a checkpoint. For example, the login controller emits `layer=controller`, `operation=login`, `step=session_created`. Service checkpoints use fixed policy and step names from `ContributorEvents`. DEBUG includes intermediate checks, rejection categories, storage operations, downstream budgets and rollback registration. INFO includes completion events. The `reason` field contains a code-defined category, never the rejected input.

For lower volume, start with `CONTRIBUTOR_LOG_LEVEL=INFO`. Remove individual named checkpoints from their classes when no longer needed. Keep the request filter and boundary timers for correlation and latency measurements.
