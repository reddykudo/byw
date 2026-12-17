# Reconstruction and coverage report
This package preserves the five original specifications byte-for-byte and retains the earlier eight documents and six split API baselines. It adds per-endpoint files, recovered details and explicit database amendments. It is a reconstruction from available conversation context and existing files, not a verbatim transcript. Earlier individual test lists, some component inventories, exact contributor response codes and some SQL column names were not recovered. Do not treat new examples or expanded tests as previously approved. Payment Service and Razorpay contracts are delegated drafts, not verified provider contracts. No code, migrations or tests executed.

## Implementation blockers
- Resolve original DATABASE.md versus API amendments before migrations.
- Verify exact provider order reconciliation, retry reuse, webhook schema, timestamp semantics, fees and capture behaviour in sandbox.
- CAPI19 and C06 settlement/account verification deferred; no live payments until legal/tax/provider approval.
- Exact consent withdrawal, key rotation, retention, mandatory refunds and unexpected captures operational resolution remain open.
- Resolve conflicting API error codes and exact DTO fields before implementation; do not silently choose a contract.

## Reading order
AGENTS.md, REQUIREMENTS.md, ARCHITECTURE.md, DECISIONS.md, DATABASE.md, database/API_AMENDMENTS.md, API.md, api/COMMON_STANDARDS.md, individual API files, PAYMENT_FLOW.md, SECURITY.md, FRONTEND.md, TESTING.md, DEPLOYMENT.md, TASKS.md. Original files remain unchanged. Detailed API files supplement rather than erase originals. If conflict is not explicitly superseded, record blocker. Use simple meaningful names and minimal abstractions.
