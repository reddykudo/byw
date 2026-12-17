CREATE TABLE appreciation_items (
    id uuid NOT NULL,
    name varchar(25) NOT NULL CHECK (name = btrim(name) AND name <> ''),
    icon varchar(32) NOT NULL CHECK (btrim(icon) <> ''),
    price_in_paise bigint NOT NULL CHECK (price_in_paise > 0 AND price_in_paise % 100 = 0),
    is_active boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    deleted_at timestamptz,
    CONSTRAINT pk_appreciation_items PRIMARY KEY (id),
    CONSTRAINT ck_appreciation_items_deleted CHECK (deleted_at IS NULL OR NOT is_active)
);
GRANT SELECT, UPDATE (version) ON appreciation_items TO order_runtime;

CREATE UNIQUE INDEX uq_item_name ON appreciation_items (lower(name));

CREATE TABLE commission_configs (
    id uuid NOT NULL,
    commission_rate_bps integer NOT NULL CHECK (commission_rate_bps BETWEEN 0 AND 2000),
    is_active boolean NOT NULL DEFAULT true,
    effective_from timestamptz NOT NULL,
    effective_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT pk_commission_configs PRIMARY KEY (id),
    CONSTRAINT ck_commission_configs_period CHECK (effective_until > effective_from),
    CONSTRAINT ck_commission_configs_active CHECK (is_active = (effective_until IS NULL))
);
GRANT SELECT, UPDATE (version) ON commission_configs TO order_runtime;

CREATE UNIQUE INDEX uq_active_commission ON commission_configs (is_active) WHERE is_active;

CREATE TABLE orders (
    id uuid NOT NULL,
    contributor_id uuid NOT NULL,
    appreciation_item_id uuid NOT NULL,
    item_name_snapshot varchar(25) NOT NULL CHECK (btrim(item_name_snapshot) <> ''),
    item_price_in_paise bigint NOT NULL CHECK (item_price_in_paise > 0 AND item_price_in_paise % 100 = 0),
    commission_config_id uuid NOT NULL,
    commission_rate_bps integer NOT NULL CHECK (commission_rate_bps BETWEEN 0 AND 2000),
    commission_amount_in_paise bigint NOT NULL CHECK (commission_amount_in_paise >= 0),
    contributor_entitlement_in_paise bigint NOT NULL CHECK (contributor_entitlement_in_paise > 0),
    estimated_gateway_fee_in_paise bigint NOT NULL CHECK (estimated_gateway_fee_in_paise >= 0),
    estimated_gateway_tax_in_paise bigint NOT NULL CHECK (estimated_gateway_tax_in_paise >= 0),
    total_payable_in_paise bigint NOT NULL,
    currency varchar(3) NOT NULL DEFAULT 'INR' CHECK (currency = 'INR'),
    status varchar(30) NOT NULL DEFAULT 'CREATED' CHECK (status IN ('CREATED', 'PAYMENT_PENDING', 'SUCCESSFUL', 'EXPIRED')),
    payment_order_id uuid,
    last_applied_payment_revision bigint NOT NULL DEFAULT 0 CHECK (last_applied_payment_revision >= 0),
    successful_payment_id uuid,
    expires_at timestamptz NOT NULL,
    completed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT pk_orders PRIMARY KEY (id),
    CONSTRAINT uq_orders_payment_order_id UNIQUE (payment_order_id),
    CONSTRAINT uq_orders_successful_payment_id UNIQUE (successful_payment_id),
    CONSTRAINT fk_orders_appreciation_items FOREIGN KEY (appreciation_item_id)
        REFERENCES appreciation_items(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_orders_commission_configs FOREIGN KEY (commission_config_id)
        REFERENCES commission_configs(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT ck_orders_split CHECK (item_price_in_paise::numeric = commission_amount_in_paise::numeric + contributor_entitlement_in_paise),
    CONSTRAINT ck_orders_total CHECK (total_payable_in_paise::numeric = item_price_in_paise::numeric + estimated_gateway_fee_in_paise + estimated_gateway_tax_in_paise),
    CONSTRAINT ck_orders_commission CHECK (commission_amount_in_paise = round(item_price_in_paise::numeric * commission_rate_bps / 10000)),
    CONSTRAINT ck_orders_dates CHECK (expires_at > created_at AND (completed_at IS NULL OR completed_at >= created_at)),
    CONSTRAINT ck_orders_capture CHECK ((status = 'SUCCESSFUL') = (successful_payment_id IS NOT NULL)),
    CONSTRAINT ck_orders_completion CHECK ((status = 'SUCCESSFUL') = (completed_at IS NOT NULL))
);
CREATE INDEX idx_orders_item ON orders (appreciation_item_id);
CREATE INDEX idx_orders_commission ON orders (commission_config_id);
CREATE INDEX idx_orders_owner ON orders (contributor_id, created_at DESC, id DESC);
CREATE INDEX idx_orders_history ON orders (contributor_id, completed_at DESC, id DESC) WHERE status = 'SUCCESSFUL';
CREATE INDEX idx_orders_expiry ON orders (expires_at) WHERE status = 'CREATED';
GRANT SELECT, INSERT, UPDATE ON orders TO order_runtime;

CREATE TABLE order_appreciator_details (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    name_encrypted bytea,
    phone_encrypted bytea,
    message_encrypted bytea,
    sharing_consent boolean NOT NULL DEFAULT false,
    whatsapp_consent boolean NOT NULL DEFAULT false,
    consent_version varchar(20) NOT NULL CHECK (btrim(consent_version) <> ''),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_order_appreciator_details PRIMARY KEY (id),
    CONSTRAINT uq_order_appreciator_details_order_id UNIQUE (order_id),
    CONSTRAINT fk_order_appreciator_details_orders FOREIGN KEY (order_id)
        REFERENCES orders(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT ck_order_appreciator_details_presence CHECK (num_nonnulls(name_encrypted, phone_encrypted, message_encrypted) > 0),
    CONSTRAINT ck_order_appreciator_details_phone CHECK (NOT whatsapp_consent OR phone_encrypted IS NOT NULL)
);
GRANT SELECT, INSERT ON order_appreciator_details TO order_runtime;

CREATE TABLE whatsapp_notification_jobs (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    provider_message_id varchar(255),
    status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PROCESSING', 'FAILED', 'SENT', 'UNKNOWN')),
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    next_attempt_at timestamptz DEFAULT CURRENT_TIMESTAMP,
    last_attempt_at timestamptz,
    last_error_code varchar(100),
    locked_until timestamptz,
    sent_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT pk_whatsapp_notification_jobs PRIMARY KEY (id),
    CONSTRAINT uq_whatsapp_notification_jobs_order_id UNIQUE (order_id),
    CONSTRAINT fk_whatsapp_notification_jobs_orders FOREIGN KEY (order_id)
        REFERENCES orders(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT ck_whatsapp_notification_jobs_schedule CHECK ((status = 'PENDING') = (next_attempt_at IS NOT NULL)),
    CONSTRAINT ck_whatsapp_notification_jobs_attempt CHECK ((attempt_count = 0) = (last_attempt_at IS NULL) AND (status = 'PENDING' OR attempt_count > 0)),
    CONSTRAINT ck_whatsapp_notification_jobs_lease CHECK ((status = 'PROCESSING') = (locked_until IS NOT NULL)),
    CONSTRAINT ck_whatsapp_notification_jobs_completion CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
);
GRANT SELECT, INSERT, UPDATE ON whatsapp_notification_jobs TO order_runtime;

CREATE TABLE idempotency_keys (
    id uuid NOT NULL,
    idempotency_key uuid NOT NULL,
    operation varchar(64) NOT NULL CHECK (operation IN ('CREATE_ORDER', 'RETRY_PAYMENT')),
    order_id uuid,
    status varchar(20) NOT NULL DEFAULT 'PROCESSING' CHECK (status IN ('PROCESSING', 'COMPLETED', 'FAILED')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT pk_idempotency_keys PRIMARY KEY (id),
    CONSTRAINT uq_idempotency_keys_operation_idempotency_key UNIQUE (operation, idempotency_key),
    CONSTRAINT fk_idempotency_keys_orders FOREIGN KEY (order_id)
        REFERENCES orders(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT ck_idempotency_keys_completed CHECK (status <> 'COMPLETED' OR order_id IS NOT NULL)
);
CREATE INDEX idx_idempotency_keys_parent ON idempotency_keys (order_id);
GRANT SELECT, INSERT, UPDATE ON idempotency_keys TO order_runtime;

CREATE TABLE processed_events (
    event_id uuid NOT NULL,
    event_type varchar(50) NOT NULL CHECK (event_type IN ('PAYMENT_SUCCESSFUL', 'PAYMENT_FAILED')),
    order_id uuid NOT NULL,
    event_version integer NOT NULL CHECK (event_version > 0),
    payload_hash bytea NOT NULL CHECK (octet_length(payload_hash) = 32),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_processed_events PRIMARY KEY (event_id),
    CONSTRAINT fk_processed_events_orders FOREIGN KEY (order_id)
        REFERENCES orders(id) ON UPDATE RESTRICT ON DELETE RESTRICT
);
CREATE INDEX idx_processed_events_order ON processed_events (order_id);
GRANT SELECT, INSERT ON processed_events TO order_runtime;
