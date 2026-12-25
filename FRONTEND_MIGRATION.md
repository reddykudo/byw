# Public frontend migration inventory

**2026-12-25 update.** The inventory below records the original split. The dashboard and bank submission now live in frontend/arsr-contributor/src/features/dashboard on contributor.arsr.shop under /contributor. The Worker uses TUNNEL_ORIGIN. Operator features live in frontend/arsr-operator on goat.arsr.shop behind Access MFA. The original frontend is retained.

Sources inspected before extraction. Original paths below are under frontend. Public feature files live in src/features/appreciation in both projects. New projects are independent Git roots inside frontend. BYW pins both private repositories as submodules. Use `git clone --recurse-submodules https://github.com/reddykudo/byw.git` or run `git submodule update --init --recursive` after pulling in an existing clone. The account needs read access to both private repositories. Publish app changes in the corresponding repository before updating the pointer in BYW.

| Original route or feature | Source | Destination | Verification / dependency |
|---|---|---|---|
| /c/:username, identity, picture fallback, biography, category and HTTPS links | src/app/main.tsx, PublicProfile.tsx | arsr-contributor src/main.tsx, PublicProfile.tsx, plus /:username and /:username/appreciate | browser fixtures, needs profile and image origin |
| Catalogue, preview, details, validation and both consents | Appreciation.tsx, publicApi.ts | arsr-contributor same feature files | browser fixtures, needs Order |
| Pricing confirmation, idempotent create and ambiguous retry | Checkout.tsx | arsr-contributor same file | browser fixtures, needs Order |
| /orders/:orderId, checkout, callback, dismissal, polling, retry, expiry, receipt and refresh | Checkout.tsx | arsr-contributor same file | browser fixtures, needs Payment and Order |
| / and /contributor/login, session, CSRF, logout | src/app/main.tsx | original ContributorApp and LoginPage retained | private domain pending |
| /contributor/dashboard, earnings | same | original DashboardPage retained | private domain pending |
| /contributor/transactions and /contributor/transactions/:orderId | same | original TransactionsPage and TransactionDetailPage retained | private domain pending |
| /contributor/profile including upload and social links | same | original ProfilePage retained | private domain pending |
| /contributor/password including forced change | same | original PasswordPage retained | private domain pending |
| Bank API and webhook forwarding, private routes, authentication, gateway tests | worker.js, wrangler.jsonc, worker.test.js | unchanged original gateway | no bank submission or settlement screen found |
| Public API proxy, local WebP and styles | vite.config.mjs, src/app/contributor.css, appreciation.css | arsr-contributor local proxy, Pages Function, public styles | upstream required |
| Overview, contributors, appreciators, how it works, FAQ | md/REQUIREMENTS.md §1, md/FRONTEND.md and form copy, no existing informational routes | arsr-website src/main.tsx | new informational rendering |
| Terms, privacy and contact | no approved public content found | omitted pending approved text | publication pending |

## Cutover and verification

2026-12-22. Original React 19.2.4, TypeScript 5.9.3 and Vite 7.3.8 retained. No router library existed. Original frontend remains available including its CSS, tests, login and session handling. The new sites use plain links across origins and no shared storage. Existing order tabs should finish at their original origin. Do not redirect unresolved orders between sites. No private portal hostname assigned.

Separate repositories at frontend/arsr-website and frontend/arsr-contributor contain their own lockfiles, public configuration, tests, READMEs and Pages instructions. Publish each independently only after authorization. Original Git history and remotes untouched. The informational site keeps the byw logo and uses product descriptions without claiming live availability.

- Website → www.arsr.shop. VITE_CONTRIBUTOR_APP_URL points to the public username form. No backend.
- Contributor → contributor.arsr.shop. VITE_WEBSITE_URL points to www. VITE_SANDBOX_CHECKOUT defaults false. Local Vite uses the three documented service ports and optional CONTRIBUTOR_IMAGE_DIR. Server-only PUBLIC_API_ORIGIN selects a verified existing gateway. Never expose private keys in the browser.
- Both use Node 24, main, repository root, npm run build and dist. Pages serves SPA deep links without a top-level 404.html. Review the old proposed tunnel mapping first. The contributor hostname now belongs to Pages and must not also point to an NGINX tunnel.
- No backend CORS changes. The original same-origin Worker rejects foreign writes. The contributor Pages Function forwards only the required public methods and images. Do not deploy just dist without the functions directory. No additional hostname, credentialed browser request or webhook relay introduced.
- Before public checkout, verify the original gateway URL, service bindings including missing PAYMENT, image publishing and a real sandbox transaction under the deployed headers. Original ambiguous-create reload limitation remains if no order ID was received. This migration adds an immediate submission guard for a same-turn duplicate identified in browser tests and handles the provider failure event with authoritative status rechecks.

### Evidence

Clean copies using only each Git root’s nonignored files passed npm ci, npm run typecheck, npm run lint, npm test and npm run build with Node 24.24.0. Website passed two Playwright runs. Contributor passed twelve Playwright cases across mobile and desktop and two Node proxy tests. These cover the public rows above using fixtures, including failure, dismissal, safe retry, consent, verification callback, status polling, expiry and receipt refresh. The provider and backend were simulated. The initial duplicate submission case failed on both widths, then passed after the guard. Original node --test worker.test.js passed 11 tests. Portal screens were retained without new browser validation.

Wrangler 4.175.0 pages dev on both isolated builds passed direct nested paths, asset byte comparisons and Referrer-Policy checks. Contributor gateway returned 404 for private access and 503 with no gateway configured. No services listened on 8081, 8082 or 8083. No payment, DNS update or deployment occurred during local testing. Both frontend repositories were subsequently published privately on GitHub.
