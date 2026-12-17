# CAPI08 — OWN_PROFILE

GET /api/v1/contributors/me; unrestricted session, own identity only. Return own profile/contact/category/biography/picture/social links/status, no hashes or bank details. ACTIVE/INACTIVE allowed; blocked/deleted/revoked401, forced change403.

## Profile
GET own profile includes own identity/contact, category, biography, picture, social links, status; never hashes or bank details. PATCH multipart/form-data parts `profile` JSON and `picture` binary, at least one. Proposed profile JSON {biography,secondaryPhone,socialLinks:[{platform,url,displayName}]} with omitted fields unchanged, explicit null clears optional scalar; socialLinks replacement semantics proposed, soft-delete replaced rows. Only editable fields allowed; name/username/email/primary phone/category/status operator-only. Biography max100 codepoints plain text; secondary phone +91[6-9][0-9]{9}, differs primary, AES256GCM. Max10 active links, HTTPS, approved platforms/domain checks, no DNS lookup; parent lock for count. JPEG/PNG/WebP max5MiB, decode safely and reencode512x512 WebP UUID filename, persistent volume; coordinate file write and DB update with orphan cleanup. Old files retention unresolved.


## Shared execution contract
Use the original API.md envelope: success, code, message, data, errors, requestId, timestamp. Errors have null data except explicitly approved safe conflict metadata; errors array contains field/code/message. UTC ISO timestamps, canonical UUIDv4 (case-insensitive input normalized lowercase, no trimming), integer paise Long, INR. Reject unknown/duplicate JSON properties, coercion, unexpected query and nonempty body on bodyless routes. Nginx replaces public X-Request-ID; internal callers propagate it with scoped X-Internal-API-Key. JSON responses no-store, nosniff; 405 Allow, 429 Retry-After. No secrets or PII in logs. No cross-database SQL. SQL statement timeout 3s; mutations lock timeout 2s where specified. No network in DB transactions. No automatic retry of ambiguous external mutations. Test with real PostgreSQL, not H2. All examples and test expansions below are reconstruction/design, not executed results. Original exact historical component names or individual test lists not recovered are not claimed as approved.

## Test design
- ownership: assert response, side effects and privacy invariants.
- missing credentials: assert response, side effects and privacy invariants.
- status: assert response, side effects and privacy invariants.
- null optional fields: assert response, side effects and privacy invariants.
- decrypt failure: assert response, side effects and privacy invariants.
- no bank details: assert response, side effects and privacy invariants.
- no cache: assert response, side effects and privacy invariants.

Historical scenario budget: 67. Exact historical individual tests not recovered. Routes and DTO shapes not explicitly preserved are proposed; see baseline API and original specifications.
