# Payment flow — V1 sandbox implementation specification

Status: delegated engineering baseline, not implemented or provider-certified. Read REQUIREMENTS.md, ARCHITECTURE.md, DATABASE.md, DECISIONS.md and API.md first. API amendments supplement the older schema; do not overwrite source documents. Settlement is excluded.

## Ownership and invariants
Contributor owns identity and eligibility; Order owns catalogue, commission, order snapshots, consent, receipt and WhatsApp jobs; Payment owns provider evidence, attempts, acceptance, ledger and outbox. Each owns its database. No network calls inside DB transactions. No distributed transaction. All money is integer paise, INR; timestamps UTC, display IST. One item, one business order, one payment aggregate, potentially multiple verified attempts, at most one accepted capture. This does not guarantee only one external charge. No new checkout after expiry or accepted success.

## Pricing
A = item price, R = commission basis points (0–2000), C = HALF_UP(A*R/10000), E = A-C. Payment estimates F=HALF_UP(T*f/10000), G=HALF_UP(F*g/10000), T=A+F+G using smallest valid fixed point, bounded convergence and overflow-safe arithmetic. Example A=10000,C=1000,E=9000,F=205,G=37,T=10242. Rates illustrative, not a provider quote. Store all snapshots immutably; actual fees are separate ledger entries. Preview is advisory; creation reconfirms all pricing fields and rejects any change with 409 PRICE_CHANGED. No custom amount or automatic acceptance of new pricing.

## Happy path
```mermaid
sequenceDiagram
 participant B as Browser
 participant O as Order
 participant C as Contributor
 participant P as Payment
 participant R as Razorpay
 B->>O: Price preview
 O->>P: Fee estimate
 B->>O: Create order + UUID idempotency key
 O->>C: Eligibility (sandbox stub only until CAPI19)
 O->>P: Reconfirm fee estimate
 Note over O: Commit order, snapshots, consent, reservation
 O->>P: Create payment aggregate (key = order UUID)
 Note over P: Commit aggregate and creation claim
 P->>R: Create provider order
 Note over P: Persist provider association
 P-->>O: Checkout + aggregate ID + revision
 Note over O: Persist association and PAYMENT_PENDING
 O-->>B: Checkout parameters
 B->>R: Provider checkout
 B->>P: Verify callback
 R->>P: Signed webhook (may arrive first)
 P->>R: Fetch authoritative evidence
 Note over P: Atomic accepted capture, ledger, revision, outbox
 P->>O: PAYMENT_SUCCESSFUL (durable delivery)
 Note over O: Atomic success, dedup, audit, optional WhatsApp job
 O-->>P: 200 after commit
 B->>O: GET order status
 O-->>B: Verified receipt
```

## Order creation and retry transactions
T1 reserve permanent public UUID key (CREATE_ORDER or RETRY_PAYMENT); duplicate409, no replay. T2 read snapshots and validate; external eligibility and fee estimate outside tx. T3 lock reservation, item and commission configuration for creation (retry locks existing order); revalidate and persist order/association to reservation before external mutation. T4 after Payment response lock reservation then order; validate association, revision, deadline, snapshots and state; persist checkout-ready transition and complete reservation. Never overwrite concurrent success. Creation response lost: recover by same key and original body where available; GET known order; do not create a fresh order automatically. Retry uses a fresh public key per explicit attempt, stable internal reservation UUID across transport retries. Only CREATED, unexpired, definitive no accepted/unresolved attempt and atomic Payment authorization qualify. Preserve all original snapshots and expiry. Existing checkout uses GET, not retry POST. Payment P08 partial unique processing retry prevents simultaneous authorization. Missing payment row is not proof of noncreation.

## State machines
| Aggregate | Allowed transitions and guards |
|---|---|
| Order | CREATED→PAYMENT_PENDING on checkout authorization; CREATED/PAYMENT_PENDING/EXPIRED→SUCCESSFUL on accepted verified capture; PAYMENT_PENDING→CREATED only definitive failure before expiry with no unresolved/accepted payment; CREATED/PAYMENT_PENDING→EXPIRED only deadline and safe resolution; SUCCESSFUL terminal |
| Payment order | INITIATED→CREATING→CREATED/UNKNOWN/FAILED; UNKNOWN→CREATED/CREATING/FAILED only authoritative resolution; FAILED→INITIATED only definitive noncreation; CREATED→PAID on acceptance, terminal |
| Attempt | PENDING→AUTHORIZED/CAPTURED/FAILED; AUTHORIZED→CAPTURED/FAILED; FAILED→AUTHORIZED/CAPTURED on verified late evidence; CAPTURED terminal |
| Idempotency | PROCESSING→COMPLETED/FAILED; uncertain stays PROCESSING |
| Outbox/webhook | PENDING→PROCESSING→DELIVERED or PROCESSED (use exact table-specific enum), retryable failure reschedules, exhausted/permanent failure terminal pending operator recovery |
| WhatsApp | PENDING→PROCESSING→SENT/FAILED/UNKNOWN; safe retries reschedule; UNKNOWN never blindly resend |

## Provider verification and capture
Adapter only in Payment. Persist creation claim before POST /orders; receipt correlation is not idempotency. Timeout or ambiguous provider response → UNKNOWN; reconcile with documented provider discovery, no blind second create. Callback POST /api/v1/payments/verify is a proposed API route; verify HMAC using stored provider order ID + `|` + payment ID and API secret, then fetch provider evidence. Webhook verifies raw bytes with separate secret before parsing, stores sanitized allowlist and acknowledges only durable receipt. Signature or AUTHORIZED alone is not success. Validate provider order association, payment ID, amount, INR, captured status and verified timestamps. No fabricated attempt IDs or capture timestamps. Worker and callback share acceptance transaction.

Under payment aggregate lock: record verified attempt; matching capture accepted once via partial unique index; commit PAID, revision, financial transaction and entries, payment event and immutable outbox together. Extra or mismatched capture → UNEXPECTED_CAPTURE, no extra entitlement/commission, critical investigation and mandatory refund resolution. Never discard captured money on order expiry, contributor block or event failure. Actual fee/tax unknown is not zero. Refund/chargeback/correction append signed ledger; historical success remains. Dashboard net = signed contributor entitlement, not payout. No voluntary refund API; mandatory obligations remain a launch gate.

## Payment event consumer
POST /internal/v1/orders/payment-events; Payment scoped key, 4KiB strict versioned JSON, event UUID, revision, order/contributor/payment aggregate IDs. Successful payload must match all seven monetary/currency properties. Failure payload represents verified attempt plus aggregate flags. SHA-256 canonical validated event fingerprint (stable property order, lowercase UUID, UTC instant, exact integers, UTF-8); exclude transport headers. O07 event_version/payload_hash immutable. Duplicate same hash →200; conflicting UUID →409. Precheck duplicate then lock order and atomically reserve event; unique constraint is authority. Normal transaction: order lock → processed event → order update → optional job → audit. No decrypt, HTTP or provider call inside. Rollback all on required effect failure. Return 200 only after commit. Missing association or ambiguous revision: release lock, GET authoritative aggregate, reacquire and revalidate; never bind unknown aggregate solely from event. One aggregate UUID assigned once. SQL3s, lock2s, overall proposed15s.

| Revision relation | Behaviour |
|---|---|
| Lower | Valid stale failure acknowledged, no mutation; stale success on non-successful order requires authoritative reconciliation; conflicting accepted ID rejected |
| Equal | Check consistency with already observed state; apply missing valid success, reconcile contradictions |
| Higher | Evaluate evidence, allow gaps; advance only validated state, never regress success |

Success sets successful_payment_id once, completed_at = injected Clock at local confirmation, last applied revision monotonic. Preserve original capture time in Payment. Same accepted ID no duplicate effects. Late success from EXPIRED allowed; post-deadline capture alert. Timestamp source/skew policy remains unverified. Definitive failure with no unresolved/accepted may reopen before deadline, expire after deadline; other failure preserves state. No failed-payment WhatsApp.

## Recovery and jobs
| Job | Schedule / limits | Safety |
|---|---|---|
| Order expiry | 60s, batch100, deadline30m | Lock/revalidate; unresolved stays pending, no checkout after deadline |
| Stale idempotency | 60s, stale5m, batch50 | Version fence; exact operation/aggregate recovery; missing/unavailable not proof |
| Payment creation reconciliation | 60s baseline | UNKNOWN stays unresolved until verified; no blind create |
| Webhook | 5s, max6, lease60s | SKIP LOCKED, version fence, jitter30s–15m |
| Outbox | 5s, max10, lease60s | Same event UUID/payload; jitter30s–15m; validate acknowledgement |
| WhatsApp | max3, delays1m/5m, lease60s | Unique order job; consent+phone; safe retries only |

Lease must cover work or use fencing. Outbox transport/429/503/504 retry; 500/502 bounded retry and alert; permanent 400/401/403/404/405/409/413/415 fail and investigate. Manual replay exact event after repair; never delete ledger or invent event ID. Uncertain commit resolved by same-key/event lookup. Stale retry escalation 15m warning, 60m high, 24h critical. WhatsApp SENT means provider accepted, not delivered; ambiguous UNKNOWN, no resend. Decrypt only required phone outside tx. Job failure does not reverse payment.

## Receipt and acceptance
GET Order status is read-only; local success yields receipt/reference, no Payment call. Nonterminal authoritative success means finalizing, no receipt until local commit. UNKNOWN suppresses checkout/retry. Deadline flag independent of order status. Receipt is not GST invoice. Test lost responses, duplicate callbacks/webhooks, concurrent capture, late capture, out-of-order events, rollback, no duplicate ledger/job, no cross-owner data, exact snapshots and provider sandbox evidence. Provider retry/discovery, capture timing, fee variance, account verification, settlement and legal/tax gates remain unresolved.


## Detailed specification supplement
Read RECOVERY_AND_COVERAGE.md, database/API_AMENDMENTS.md and the per-endpoint files under api/. Historical test budgets are not executed tests. Resolve documented conflicts before coding; do not invent missing historical approvals.
