-- Immutable provider evidence. Keep the send worker's lease and outcome independent.
CREATE TABLE whatsapp_delivery_events (
    job_id uuid NOT NULL REFERENCES whatsapp_notification_jobs(id),
    provider_message_id varchar(255) NOT NULL,
    delivery_status varchar(10) NOT NULL CHECK (delivery_status IN ('sent','delivered','read','failed')),
    occurred_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (provider_message_id, delivery_status)
);
CREATE INDEX whatsapp_delivery_job ON whatsapp_delivery_events(job_id);
CREATE INDEX whatsapp_provider_lookup ON whatsapp_notification_jobs(provider_message_id)
    WHERE provider_message_id IS NOT NULL;
GRANT SELECT, INSERT ON whatsapp_delivery_events TO order_runtime;

-- Arrival order is unreliable. Keep contradictory failure evidence available for review.
CREATE VIEW whatsapp_delivery_summary AS
SELECT job_id, provider_message_id,
       CASE WHEN bool_or(delivery_status='read') THEN 'read'
            WHEN bool_or(delivery_status='delivered') THEN 'delivered'
            WHEN bool_or(delivery_status='failed') THEN 'failed'
            ELSE 'sent' END AS delivery_status,
       bool_or(delivery_status='failed') AS failure_seen
FROM whatsapp_delivery_events
GROUP BY job_id, provider_message_id;
GRANT SELECT ON whatsapp_delivery_summary TO order_runtime;
