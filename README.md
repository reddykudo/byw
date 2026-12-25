# Appreciation Platform — V1

## Recover the sandbox source

Use Git with access to all four repositories. The parent pins each independent frontend at its tested commit.

```sh
git clone --branch v0.5.6-sandbox --recurse-submodules https://github.com/reddykudo/byw.git
cd byw
git submodule status --recursive
```

For an existing checkout with local edits, clone separately. For ongoing development use main and run `git submodule update --init --recursive` after pulling. Release tags identify sandbox source only. See [current blockers](BLOCKERS.txt), [task evidence](TASKS.md) and [operator setup](md/OPERATOR_MANAGEMENT.md).

Build each service with Java 21 and Maven (`mvn test`, then `mvn -Psandbox -DskipTests package`). In each frontend use Node 24 and `npm ci`. Run `npm run build` for the website and contributor, and `npm test` for the operator. Deploy arsr-contributor before arsr-operator. Use wrangler.management.jsonc for management. Check the Access policy, MFA, secrets, OPERATOR_ORIGIN and the four dashboard flags MANAGEMENT_ENABLED, BANK_REVIEW_ENABLED, PRICING_ENABLED and INVESTIGATIONS_ENABLED after each rollout. The read-only config omits the management binding.

Git cannot restore AWS data or credentials. Recover the original versioned encryption and HMAC keys, databases, contributor images, runtime secrets, TLS trust material and tunnel credentials from protected storage. Verify Flyway history before migrations. Never seed a restored database. Off-host restore testing remains open.

India-first voluntary appreciation platform. Supporters (Appreciators) can thank approved Contributors using one fixed-price appreciation item without creating an account. Contributors have a private dashboard; the Operator manually manages onboarding, catalogue and commission. No custom amount, public admin API or live settlement in sandbox.

## Architecture
Java Spring Boot + Maven, three services (Contributor, Order, Payment), PostgreSQL separate DBs/users, Flyway, REST, transactional outbox, Nginx, React TypeScript Vite. Razorpay sandbox only. Payment owns provider evidence and ledger; Order owns order state and consent; Contributor owns identity. No cross-DB reads. See architecture and API specs for exact contracts.

## Suggested repository layout
```
appreciation-platform/
  README.md
  AGENTS.md
  TASKS.md
  docs/
    REQUIREMENTS.md
    ARCHITECTURE.md
    DATABASE.md
    DECISIONS.md
    API.md
    PAYMENT_FLOW.md
    SECURITY.md
    FRONTEND.md
    TESTING.md
    DEPLOYMENT.md
  contributor-service/
  order-service/
  payment-service/
  frontend/
  infra/
```
The five original specs remain unchanged. Split API files may also live in docs/api. API schema amendments must be incorporated into Flyway; do not execute illustrative ALTER statements blindly or duplicate columns. Paths are proposed, not an assertion that code exists.

## Getting started
Prerequisites: compatible JDK and Maven (or wrapper), Node LTS/npm, Git, Docker Compose, optional Postman. Verify versions against actual build files. On MacBook Apple Silicon prefer native tools/images. Follow AGENTS and TASKS before writing code. Create local configuration from .env.example once available; never commit secrets. Use fake provider for routine tests and Razorpay test keys only for opt-in sandbox integration.

Once scaffolding exists, run each service's `mvn verify` (or `./mvnw verify`), frontend `npm ci` and `npm run build`, and `docker compose up --build -d` from the configured compose directory. These are intended commands, not verified runnable commands yet. See DEPLOYMENT for DB initialization, migrations, health checks and webhook tunnel safety. See TESTING for test suites and release evidence.

## Development workflow
Read all specs, identify conflicts, select one small TASKS item, implement readable code, run tests, record evidence and move to next. Use meaningful variable names and simple control flow. Do not overengineer. No real payments, no deferred settlement code, no destructive migration, no secrets or PII in logs. User delegated routine design choices; document material assumptions and ask only when necessary.

## Current status
Five original design documents and API bundle exist; eight supporting documents provided. Implementation/test execution not verified. C06/CAPI19, settlement, provider guarantees, legal/tax/privacy and production operations remain open. No live release authorization. Start at M00 in TASKS.md.
