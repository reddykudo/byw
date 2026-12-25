# WhatsApp delivery evidence | Order sandbox

This supplements O05/OAPI09. The send response alone cannot confirm delivery.
Use Order V7 with the existing sandbox and razorpay-test profiles. Neither the
sender nor the webhook is active under prod or production.

## Rollout

1. Back up order_db and check the archive. Back up the Order JAR, environment,
   NGINX includes and Worker version. Verify Flyway info shows only V7 pending
   on order_db. Run flyway:migrate and flyway:validate via the existing TLS
   tunnel with order_migration. No existing jobs are rewritten.
2. Check for unsuppressed pending and processing jobs before restarting.
   Keep the two infinite schedules and prior UNKNOWN job intact. Combine
   whatsapp-system.env and whatsapp-webhook.env privately on Order, replacing
   WhatsApp keys only. Use one entry per key, root:root mode 0600.
   Retain WHATSAPP_BUSINESS_ACCOUNT_ID and WHATSAPP_PHONE_NUMBER_ID as numeric
   IDs of the test account. Use WHATSAPP_APP_SECRET (32 hex characters),
   WHATSAPP_WEBHOOK_VERIFY_TOKEN (64 lowercase hex characters), and
   WHATSAPP_WEBHOOK_ENABLED=true. Sender WHATSAPP_ENABLED is independent.
   The copied local file defaults to false. Set true only during authorized
   sandbox testing. Use the messaging token for the assigned test assets.
   WHATSAPP_TOKEN_EXPIRES_AT optionally takes the exact UTC token expiry,
   e.g. ISO instant with Z. Never infer the timestamp from token length.
3. Install the sandbox Order JAR, restart byw@order once and check health
   on loopback port 9082. Deploy infra/aws-five/public.inc and order.inc
   together. Test nginx -t before reload. Deploy frontend/arsr-contributor
   with its existing Wrangler route. Keep credentials off the frontend.
4. Disable or redact URL query logging at the edge before verification.
   Configure https://contributor.arsr.shop/api/v1/webhooks/whatsapp and the
   verification token in Meta. Subscribe to messages on the correct account.
   Test dashboard callbacks first. An unpublished app may restrict events.
   Test only with a newly consented sandbox recipient and check the summary.
5. Roll back by restoring the previous Worker, both includes, JAR and environment,
   then validating NGINX and Order health. Leave additive V7 in place.
   Never replay notifications to test rollback.

## Public protocol

GET requires hub.mode=subscribe, hub.verify_token and numeric hub.challenge.
The Worker also accepts hub_mode, hub_verify_token and hub_challenge once
each when identical to their dotted equivalents. Conflicts, repeated names
and unrelated parameters are rejected before forwarding. The production Worker route forwards only the token and
challenge as private headers with no query. Order compares the token and
returns the challenge verbatim as text on success. Invalid input is denied.
POST requires application/json up to 256 KiB and X-Hub-Signature-256
(sha256= plus lowercase HMAC-SHA256 of raw bytes using the app secret).
Order returns its standard envelope with WHATSAPP_WEBHOOK_RECEIVED on 200,
403 for invalid signatures, 400 for bad JSON, 503 for a storage failure.
Edge limits can also reject requests. Retry of partially stored batches
is safe. Only matching WABA, sender and messages status events qualify.
No incoming message content, recipient details or raw payloads are persisted.

New sends include the random notification job UUID in biz_opaque_callback_data.
If absent, exactly one stored provider message ID must match. Unknown historical
jobs without either identifier cannot be attributed. Never match by amount or
phone. Signed callbacks never modify orders, dispatch status or retry schedules.
The provider message ID and status form the deduplication key. Distinct events
are append-only. Read the summary independently of worker acceptance.

```sql
SELECT j.order_id, j.status AS dispatch, j.attempt_count,
       s.delivery_status, s.failure_seen
FROM whatsapp_notification_jobs j
LEFT JOIN whatsapp_delivery_summary s ON s.job_id = j.id
ORDER BY j.created_at DESC LIMIT 10;
```

## Monitoring

Inspect local Actuator metrics order.whatsapp.steps and order.whatsapp.webhooks.
Investigate increases in UNKNOWN, FAILED, workerError, leaseExpired, failed,
storageError, unmatched, wrongAccount, wrongSender and malformed. Look for
authenticationRejected, providerRejected and throttled in Order logs.
Client warnings include HTTP status, bounded numeric metaCode and optional
metaSubcode when provided, and retryEligible before the worker attempt limit.
Never reset a failed job to collect diagnostics. Use a fresh opted-in test. Watch invalidSignature spikes. Alert on
order.whatsapp.token.remaining.seconds below seven days when configured.
This gauge uses operator-supplied expiry, not a Meta introspection request.
Metrics are local. External alert routing and production sender approval are
separate work. Do not log tokens, request URLs with queries or request bodies.

Run bash infra/aws-five/check-investigations.sh from repository root with
PostgreSQL 18 binaries and cached Maven dependencies. It uses a disposable
cluster, mock records and no provider calls.
