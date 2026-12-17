# Frontend — React + TypeScript + Vite

Mobile-first, restrained palette, accessible forms. API.md is contract authority; routes below are proposed browser routes, not additional backend APIs. No appreciator account, public earnings, admin UI, bank editing or settlement controls. Use existing visual direction in REQUIREMENTS; no new mockup required.

## Routes and screens
| Browser route (proposed) | Purpose | API |
|---|---|---|
| /c/:username | Public contributor and appreciation | CAPI01, OAPI01, OAPI02, OAPI03 |
| /orders/:orderId | Checkout recovery, status, receipt | OAPI04, OAPI05, Payment verify |
| /contributor/login | Login | CAPI05/06/03 |
| /contributor/dashboard | Lifetime/current month earnings | CAPI16 |
| /contributor/transactions | Paginated history | CAPI17 |
| /contributor/transactions/:orderId | Own transaction detail | CAPI18 |
| /contributor/profile | View/edit permitted fields | CAPI08/09 |
| /contributor/password | Change/forced change | CAPI07 |

## Public appreciation journey
Load public profile and catalogue independently in parallel; disable Proceed until both succeed, valid selection and eligibility established by backend. Public profile active status is not provider readiness; final eligibility enforced server-side (sandbox stub until CAPI19). Render loading, not found, empty catalogue, retryable failure independently. Display contributor name, picture, category, bio and safe social links. Select exactly one global item. Optional name/phone/message; name50, message250 Unicode codepoints, phone Indian +91 format. Separate unchecked sharing and WhatsApp consent; WhatsApp requires phone; explain anonymous disclosure. Never require phone to pay. Fetch preview on selection; cancel stale requests, show item/estimated fee/tax/total INR; use integer paise formatting, no client fee calculation. Confirm exact pricing, disable double submit. Create with crypto.randomUUID key, retain same key on ambiguous transport. PRICE_CHANGED → fresh preview, explicit confirmation and new key. Never silently charge changed total.

## Checkout and status
Load verified provider checkout script only when needed; use returned public key, provider order ID, amount and currency. Never send secret or optional supporter PII to provider. Callback maps razorpay_order_id/payment_id/signature to proposed verify DTO; callback is not proof. On dismissal/failure/verification response navigate to order status and GET. Do not automatically retry payment. Keep order UUID in URL; sessionStorage only pending create/retry keys and minimal association, no PII, checkout or receipt persistence. Original create body in memory only; if lost and key alone insufficient, show recovery guidance rather than new charge.

| Status evidence | UI |
|---|---|
| CREATED + retryAllowed | Explicit Retry button, fresh GET before action |
| PAYMENT_PENDING + CHECKOUT_READY | Explicit Continue payment, fresh GET before checkout |
| PROCESSING/PAYMENT_IN_PROGRESS/UNKNOWN | Pending or checking; no checkout/retry |
| Payment SUCCESSFUL but Order not successful | Finalizing receipt; no payment button |
| Order SUCCESSFUL | Receipt/reference, item, fee/tax, total and paid time |
| Deadline reached | No new checkout; pending evidence may still reconcile |
| Resolved EXPIRED | Expired, no retry on same order |

Poll immediate GET; 0–30s every5s, 30–120s every10s, 120–300s every30s, then manual refresh. Delay after response with jitter, one request in flight, pause hidden/offline, resume within same budget. Stop when checkout/retry/receipt/resolved expiry available. AbortController and generation IDs prevent stale updates. BroadcastChannel best effort coordination without PII/keys; backend is authority. Retry POST uses new UUID only for explicit new retry, same key on uncertain transport; 202 processing or409 duplicate → GET. No auto POST on refresh. Receipt is not tax invoice.

## Contributor journey
GET session, fetch CSRF token, login with credentials same-origin; refresh CSRF after rotation. Route guards distinguish authenticated, forced password change, unauthenticated and service unavailable. Never logout due to upstream502/503. Logout CSRF, clear memory and abort requests. Dashboard show lifetime/currentMonth IST count, gross, commission, net; signed adjustments supported, no missing-data zero substitution or payout claim. History default20 cursor, Load more manual, preserve existing rows on error, no polling. Detail generic not found. Anonymous shows no hidden fields; render consented supplied values only. Profile PATCH multipart profile JSON and optional picture; only bio, secondary phone, links and picture editable; preview image locally, revoke object URL; no bank/status/name/email edits. Password form current/new/confirmation, no persistence, session invalidation handled.

## Component and state plan
`src/app` routing/providers; `features/appreciation`, `checkout`, `orders`, `auth`, `dashboard`, `transactions`, `profile`; `shared/api` typed envelope/error/timeout/request correlation; `shared/ui` form, loading, empty, error, money, status, accessible modal. Proposed structure, adapt to repo. Fetch wrapper validates envelope, uses credentials same-origin for contributor, never retries mutations automatically. Separate server state from transient form state; clear on account switch. Use semantic labels, keyboard focus, live regions for payment updates, visible errors, contrast and responsive layout at 320px+. No raw HTML or sensitive analytics. Test with Vitest and Playwright; mock provider script, sandbox manual checkout separate. Verify all states, price change, duplicate clicks, lost responses, stale fetch, hidden/offline, consent, CSRF, forced password change and accessibility.


## Detailed specification supplement
Read RECOVERY_AND_COVERAGE.md, database/API_AMENDMENTS.md and the per-endpoint files under api/. Historical test budgets are not executed tests. Resolve documented conflicts before coding; do not invent missing historical approvals.
