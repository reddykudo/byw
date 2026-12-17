# Appreciation Platform â€” Product Requirements

| Attribute | Value |
|---|---|
| Version | 1.0-draft |
| Date | 2026-12-13 |
| Release | V1 |
| Market | India |
| Status | Requirements baseline; production approvals pending |

## 1. Product overview

The Appreciation Platform enables people to voluntarily express financial appreciation to contributors through shareable public pages. Contributors need not belong to a particular profession. Appreciation does not promise exclusive content, goods or services in return; the catalogue items represent appreciation options rather than physical purchases.

V1 prioritizes a simple, reliable end-to-end experience over premature optimization. Development initially uses payment-provider sandbox environments.

## 2. Terminology and roles

| Term | Definition |
|---|---|
| Contributor | An approved individual who receives appreciation. |
| Appreciator | A person who sends appreciation without registering. |
| Operator | Platform team responsible for manual onboarding, configuration and operational intervention. |
| Appreciation item | A globally available fixed-price appreciation option. |
| Order | A request to appreciate a contributor using one item. |
| Payment attempt | An attempt to pay for an order. |
| Settlement | Distribution of funds to the contributor, distinct from customer payment. |

There are two user-facing roles: Contributor and Appreciator. Operator activities are manual in V1; no dedicated operator dashboard or authentication system is required.

## 3. Contributor requirements

| ID | Requirement |
|---|---|
| CON-01 | Individuals of any profession may be considered for onboarding, subject to manual operator review and approval. |
| CON-02 | Each contributor shall have exactly one public appreciation page and a unique username. |
| CON-03 | The operator shall derive and assign the username from the contributor's full name, resolving collisions. |
| CON-04 | Contributors cannot change usernames. Exceptional changes are operator-only; old-link redirects are excluded from V1. |
| CON-05 | Only the operator may enable, block or deactivate contributors from receiving appreciation. |
| CON-06 | Payment eligibility requires both platform approval/active status and applicable provider verification and activation. Provider activation cannot override an operator block. |
| CON-07 | Bank details and provider account information are not editable by contributors. Changes are operator-controlled and subject to provider verification. |
| CON-08 | Contributors may authenticate using email and password. The operator supplies the initial password securely. |
| CON-09 | Contributors may change their password voluntarily; first-login password changes are not mandatory. |
| CON-10 | Public contributor registration is excluded. |
| CON-11 | The authenticated dashboard shall display transaction history, successful appreciation count, net earnings, payment status and settlement status separately. |
| CON-12 | Public pages shall not expose earnings, appreciation counts or appreciation messages. |
| CON-13 | Transaction report downloads are excluded from V1. |

### 3.1 Onboarding and profile fields

| Field | Required | Modification permission |
|---|---|---|
| Full name | Yes | Operator |
| Username | Yes; operator assigned | Operator, exceptional cases only |
| Primary contact number | Yes | Operator |
| Secondary contact number | No | Contributor |
| Email | Yes | Operator |
| Profile picture | Yes | Contributor |
| Contributor category | Yes | Operator |
| Biography | No | Contributor |
| Social media links | No | Contributor |
| Bank verification | Before accepting payments | Operator-controlled provider workflow |
| KYC | As required by provider and applicable law | Provider-supported workflow |

Categories must be selected from a fixed list. Proposed initial values: Science, Technology, Education, Sports, Nature, Arts, Music, Entertainment, Social Service, Literature and Others. Exact list remains configurable by the operator and is not a finalized taxonomy.

Public pages expose only intended public profile information (name, username, picture, category, biography and approved social links). Contact and financial information must not be exposed by default. Provider-supported verification should be used where available; the exact onboarding workflow requires provider confirmation.

## 4. Appreciator requirements

| ID | Requirement |
|---|---|
| APR-01 | Appreciators shall access a contributor's public page through its shareable link without login or registration. |
| APR-02 | Appreciators shall select exactly one active appreciation item per order. |
| APR-03 | Name, phone number and appreciation message shall be optional. |
| APR-04 | Appreciators shall explicitly choose whether to share their submitted personal details and message with the contributor. No consent means anonymous visibility. |
| APR-05 | Without consent, the contributor shall not receive the appreciator's identity, phone number or message. |
| APR-06 | Appreciation messages shall never appear publicly. With consent, they may appear in the authenticated contributor dashboard. |
| APR-07 | The total payable amount and charge breakdown shall be disclosed before payment. |
| APR-08 | Appreciators shall receive a transaction reference or receipt and an accurate payment status. |

## 5. Appreciation catalogue

| ID | Requirement |
|---|---|
| CAT-01 | Only the operator shall maintain the global appreciation catalogue. |
| CAT-02 | All contributors shall offer the same active items at the same fixed prices. |
| CAT-03 | Custom amounts, contributor-specific items and contributor-specific pricing are excluded. |
| CAT-04 | Items shall be deactivated rather than permanently deleted; inactive items are hidden from new orders. |
| CAT-05 | Historical orders shall retain the original item name and price regardless of catalogue changes. |
| CAT-06 | No additional platform-configured transaction amount limits are required; provider and regulatory limits still apply. |

Example items include Tea, Dosa and Biscuits. Names and prices are illustrative until configured by the operator.

## 6. Order requirements

| ID | Requirement |
|---|---|
| ORD-01 | An order shall identify one eligible contributor and one active item, together with optional appreciator details and consent. |
| ORD-02 | The backend shall validate contributor eligibility, item availability and authoritative pricing before accepting an order. |
| ORD-03 | Orders shall preserve the selected item, price, applicable commission and quoted charge breakdown. |
| ORD-04 | Unpaid orders expire 30 minutes after creation and are retained for historical tracking. |
| ORD-05 | Expired orders shall not initiate new payment attempts. Existing pending attempts must still be reconciled. |
| ORD-06 | Definitively failed payments may be retried using the same unexpired order, preserving details and pricing. |
| ORD-07 | An order may have multiple payment attempts but only one accepted successful payment. Pending attempts must be resolved before retry. |
| ORD-08 | Order and payment updates shall be idempotent to prevent duplicate processing. |

## 7. Payment and financial requirements

| ID | Requirement |
|---|---|
| PAY-01 | V1 shall integrate one payment provider, initially Razorpay in Test Mode. |
| PAY-02 | Payment provider checkout shall handle payment entry and authorization. The platform shall not collect raw card credentials or UPI PINs. |
| PAY-03 | A globally configured percentage-based platform commission shall apply to the appreciation item amount, excluding additional gateway charges. |
| PAY-04 | The intended business rule is that the appreciator bears gateway charges, collected in the same transaction and disclosed before payment. This is conditional on provider approval and applicable rules. |
| PAY-05 | Financial records shall separately identify appreciation amount, gateway fee, applicable taxes, platform commission, contributor earnings and total paid. |
| PAY-06 | Quoted gateway fees and actual provider-reported fees shall be distinguishable. Applied historical pricing and commission must be preserved. |
| PAY-07 | Payment success shall be established through authenticated provider evidence, not solely through a frontend success callback. |
| PAY-08 | The system shall verify webhook authenticity and tolerate duplicate or retried events without duplicate financial effects. |
| PAY-09 | Pending payments shall be reconciled using webhooks and periodic provider status verification, even when the appreciator closes the page. |
| PAY-10 | The platform shall display pending, successful and failed payment outcomes accurately. Prolonged unresolved payments require operator review. |
| PAY-11 | Payment status and settlement status shall remain independent. Settlement failure must not mark a successful customer payment as failed. |
| PAY-12 | No voluntary refund feature is planned for V1. Mandatory refunds, reversals and chargebacks must be honoured where applicable. |
| PAY-13 | Disputes shall be handled manually through the provider dashboard, with affected financial records reconciled. |
| PAY-14 | Monetary calculations shall use exact currency arithmetic and INR; financial records must remain auditable. |

No gateway rate, tax rate or settlement timeline is assumed to be approved by the provider.

## 8. Settlement requirements â€” deferred

| ID | Requirement |
|---|---|
| SET-01 | Immediate contributor settlement is preferred, subject to provider capabilities and legal approval. |
| SET-02 | Settlement execution and failure recovery shall be designed separately from customer payment processing. |
| SET-03 | Contributor dashboards shall distinguish earnings from actual settlement outcomes. |
| SET-04 | Production payments shall not begin until the money-flow model, settlement process and recovery obligations are resolved. |

Platform collection versus provider-managed split payments remains undecided. Settlement schemas, APIs, retries and recovery funding are deferred. Sandbox payment development may proceed independently.

## 9. Notifications

| ID | Requirement |
|---|---|
| NOT-01 | Send a WhatsApp acknowledgement to the appreciator after verified successful payment if a phone number was provided, subject to applicable messaging consent and provider requirements. |
| NOT-02 | Do not send WhatsApp acknowledgements when no phone number is provided. |
| NOT-03 | Notification failure shall not alter payment or order success. |
| NOT-04 | Failed-payment notifications are excluded from V1. |

## 10. Frontend user journeys

### 10.1 Appreciator â€” three core stages

| Stage | Required experience |
|---|---|
| Before payment | Public contributor profile, global active item list, item selection, optional name/phone/message, sharing consent, charge breakdown and Proceed button. |
| During payment | Payment-provider-managed checkout, with appropriate handling of cancellation, failure and pending outcomes. |
| After payment | Transaction status page showing verified success, failure or pending state, transaction reference, amount and applicable retry option. |

The interface shall be mobile-friendly, simple and use a restrained colour palette. Proceed must be disabled until required data is loaded, a valid item is selected and contributor eligibility is established. Errors must be clearly communicated.

### 10.2 Contributor

Login â†’ authenticated dashboard â†’ transaction history and earnings â†’ permitted profile edits or password change. No public signup, bank-detail editing or self-service activation controls.

## 11. Privacy, security and reliability

| ID | Requirement |
|---|---|
| NFR-01 | Enforce authentication and authorization on all private contributor data and operations. |
| NFR-02 | Enforce appreciator consent server-side, not merely by hiding fields in the UI. |
| NFR-03 | Store passwords using secure password hashing; never retain plaintext passwords. |
| NFR-04 | Protect credentials, payment secrets and personal data from unauthorized access and logging. Use encrypted transport in production. |
| NFR-05 | Retain personal information only as long as necessary for its stated purpose, subject to applicable legal requirements. Financial records shall have a separate retention policy. |
| NFR-06 | Preserve auditable payment and financial history; reconcile provider records and prevent duplicate financial effects. |
| NFR-07 | Payment processing shall remain independent of notification delivery and frontend session availability. |
| NFR-08 | Provide clear loading, error and transaction status states. |
| NFR-09 | Isolate payment-provider-specific integration so future providers can be introduced without changing core business rules. |
| NFR-10 | Prioritize correctness and simplicity. No speculative performance targets or optimization infrastructure are required for V1. |

## 12. Confirmed implementation constraints

These decisions are recorded for context; detailed implementation belongs in ARCHITECTURE.md, API_SPEC.md and DATABASE.md.

- Java, Spring Boot and Maven; not Go.
- PostgreSQL database.
- Three backend services: Contributor Service, Order Service and Payment Service.
- REST/JSON APIs; Razorpay sandbox initially.
- Frontend loads contributor profile and global appreciation items using two independent API calls. No aggregation service, BFF or dedicated caching infrastructure in V1.
- Settlement remains a separate, deferred domain.

## 13. V1 exclusions

- Public contributor registration or appreciator accounts.
- Dedicated operator dashboard.
- Contributor-managed usernames, bank details, activation or catalogue.
- Custom amounts, multiple items per order or contributor-specific pricing.
- Public earnings, appreciation counts or appreciation messages.
- CSV/PDF transaction exports.
- Voluntary refund feature and automated dispute management.
- Multiple payment providers, username redirects and speculative optimization infrastructure.
- Automated taxation, invoicing and settlement implementation until requirements are resolved.

## 14. Decision register

| ID | Decision | Status |
|---|---|---|
| R01 | Any profession; manual operator review | Confirmed D |
| R02 | Onboarding fields, operator-assigned username, mandatory picture/category, optional secondary contact | Confirmed |
| R03 | Profile edit permissions as specified | Confirmed |
| R04 | Operator-only exceptional username changes; no redirects | Confirmed |
| R05 | Email/password; operator supplies initial password; voluntary change | Confirmed A |
| R06 | No public earnings | Confirmed D |
| R07 | No public appreciation count | Confirmed D |
| R08 | Operator-only activation/deactivation | Confirmed B |
| R09 | Dashboard-only messages with explicit consent | Confirmed B |
| R10 | Deactivate catalogue items; preserve history | Confirmed B |
| R11 | Fixed prices; no additional platform amount limits | Confirmed B |
| R12 | Retry definitive failures using same order | Confirmed A |
| R13 | Unpaid order expiry after 30 minutes | Confirmed B |
| R14 | Webhook plus periodic reconciliation | Confirmed B |
| R15 | Dashboard viewing only | Confirmed A |
| R16 | Purpose-based personal data retention | Confirmed D |
| R17 | Manual provider-dashboard dispute handling | Confirmed A |
| R18 | Settlement mechanism and failure recovery | Deferred D |
| R19 | Taxation and invoicing pending CA consultation | Deferred C |
| R20 | Sandbox development; compliance before production | Confirmed B |

## 15. Open requirements and production gates

| ID | Open issue | Resolution needed |
|---|---|---|
| OPEN-01 | Settlement | Confirm lawful money flow, provider capabilities, settlement timing, failed settlement recovery and reconciliation. |
| OPEN-02 | Taxation and invoicing | Consult CA on GST, TDS, invoicing and accounting obligations. |
| OPEN-03 | Gateway fee pass-through | Confirm provider support, permitted charges, calculation and handling of quoted/actual fee differences. |
| OPEN-04 | Legal compliance | Confirm business structure, RBI/payment regulations, provider approval, terms, privacy and dispute/refund obligations. |
| OPEN-05 | Password recovery | Decide secure contributor recovery process. |
| OPEN-06 | Data retention | Define retention periods, deletion procedures and statutory financial retention. |
| OPEN-07 | Provider onboarding | Confirm exact KYC, bank verification and account activation workflow. |
| OPEN-08 | Operational details | Finalize reconciliation intervals, escalation thresholds, category list and initial catalogue prices. |
| OPEN-09 | WhatsApp | Confirm messaging provider, consent and template requirements. |

Sandbox development may proceed. Real payments require resolution of applicable legal, tax, provider, settlement, security and privacy obligations. This document does not establish regulatory compliance or provider approval.

## 16. V1 acceptance criteria

- An operator-approved, eligible contributor has one accessible public page.
- An appreciator can select one active item, optionally enter details, choose consent and see the full payable amount.
- A sandbox payment can complete through provider checkout and reach an independently verified status page.
- Definitive failures can be retried on an unexpired order; pending payments are reconciled without unsafe retries.
- Duplicate callbacks or webhooks do not duplicate financial effects.
- Historical transactions preserve pricing and item information after catalogue changes.
- A contributor can log in, edit permitted fields and view private earnings and transaction history.
- Anonymous transactions do not expose personal details or messages to the contributor.
- Disabled contributors cannot accept new payments.
- WhatsApp acknowledgement failure does not change payment success.
- Payment and settlement statuses are not conflated.
- Production launch remains gated by the unresolved obligations listed above.

## 17. Document maintenance

This baseline records confirmed product decisions and explicitly labels unresolved implementation and operational details. Update requirement IDs and the decision register when scope changes. Architecture, database, API, frontend and test documentation should reference these requirement IDs. Do not silently interpret deferred items as approved requirements.