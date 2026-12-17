CREATE TABLE payment_orders (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    contributor_id uuid NOT NULL,
    provider varchar(30) NOT NULL CHECK (provider = 'RAZORPAY'),
    provider_order_id varchar(100) CHECK (btrim(provider_order_id) <> ''),
    amount_in_paise bigint NOT NULL CHECK (amount_in_paise > 0),
    currency varchar(3) NOT NULL DEFAULT 'INR' CHECK (currency = 'INR'),
    payment_revision bigint NOT NULL DEFAULT 0 CHECK (payment_revision >= 0),
    appreciation_amount_in_paise bigint NOT NULL CHECK (appreciation_amount_in_paise > 0 AND appreciation_amount_in_paise % 100 = 0),
    commission_amount_in_paise bigint NOT NULL CHECK (commission_amount_in_paise >= 0),
    contributor_entitlement_in_paise bigint NOT NULL CHECK (contributor_entitlement_in_paise > 0),
    estimated_gateway_fee_in_paise bigint NOT NULL CHECK (estimated_gateway_fee_in_paise >= 0),
    estimated_gateway_tax_in_paise bigint NOT NULL CHECK (estimated_gateway_tax_in_paise >= 0),
    expires_at timestamptz NOT NULL,
    status varchar(30) NOT NULL DEFAULT 'INITIATED' CHECK (status IN ('INITIATED', 'CREATING', 'CREATED', 'UNKNOWN', 'FAILED', 'PAID')),
    creation_attempt_count integer NOT NULL DEFAULT 0 CHECK (creation_attempt_count >= 0),
    last_creation_attempt_at timestamptz,
    reconciliation_attempt_count integer NOT NULL DEFAULT 0 CHECK (reconciliation_attempt_count >= 0),
    last_reconciliation_at timestamptz,
    next_reconciliation_at timestamptz,
    last_error_code varchar(100),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT pk_payment_orders PRIMARY KEY (id),
    CONSTRAINT uq_payment_orders_order_id UNIQUE (order_id),
    CONSTRAINT uq_payment_orders_provider_provider_order_id UNIQUE (provider, provider_order_id),
    CONSTRAINT uq_payment_orders_id_provider UNIQUE (id, provider),
    CONSTRAINT ck_payment_orders_split CHECK (appreciation_amount_in_paise::numeric = commission_amount_in_paise::numeric + contributor_entitlement_in_paise),
    CONSTRAINT ck_payment_orders_total CHECK (amount_in_paise::numeric = appreciation_amount_in_paise::numeric + estimated_gateway_fee_in_paise + estimated_gateway_tax_in_paise),
    CONSTRAINT ck_payment_orders_association CHECK ((provider_order_id IS NOT NULL) = (status IN ('CREATED', 'PAID'))),
    CONSTRAINT ck_payment_orders_creation CHECK ((last_creation_attempt_at IS NULL) = (creation_attempt_count = 0)),
    CONSTRAINT ck_payment_orders_claim CHECK (status <> 'CREATING' OR creation_attempt_count > 0),
    CONSTRAINT ck_payment_orders_last CHECK ((last_reconciliation_at IS NULL) = (reconciliation_attempt_count = 0)),
    CONSTRAINT ck_payment_orders_next CHECK (next_reconciliation_at IS NULL OR status = 'UNKNOWN')
);
CREATE INDEX idx_payment_orders_unknown ON payment_orders (next_reconciliation_at) WHERE status = 'UNKNOWN';
CREATE INDEX idx_payment_orders_creating ON payment_orders (last_creation_attempt_at) WHERE status = 'CREATING';
CREATE INDEX idx_payment_orders_owner ON payment_orders (contributor_id, created_at DESC, id DESC);
GRANT SELECT, INSERT, UPDATE ON payment_orders TO payment_runtime;

CREATE TABLE payment_attempts (
    id uuid NOT NULL,
    payment_order_id uuid NOT NULL,
    provider varchar(30) NOT NULL,
    provider_payment_id varchar(100) NOT NULL CHECK (btrim(provider_payment_id) <> ''),
    amount_in_paise bigint NOT NULL CHECK (amount_in_paise > 0),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    status varchar(30) NOT NULL CHECK (status IN ('PENDING', 'AUTHORIZED', 'CAPTURED', 'FAILED')),
    payment_method varchar(30) CHECK (payment_method IN ('UPI', 'CARD', 'NETBANKING', 'WALLET', 'EMI', 'PAYLATER', 'OTHER')),
    is_accepted boolean NOT NULL DEFAULT false,
    failure_code varchar(100),
    failure_reason varchar(500),
    authorized_at timestamptz,
    captured_at timestamptz,
    verified_at timestamptz NOT NULL,
    reconciliation_attempt_count integer NOT NULL DEFAULT 0 CHECK (reconciliation_attempt_count >= 0),
    last_reconciliation_at timestamptz,
    next_reconciliation_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT pk_payment_attempts PRIMARY KEY (id),
    CONSTRAINT uq_payment_attempts_provider_provider_payment_id UNIQUE (provider, provider_payment_id),
    CONSTRAINT uq_payment_attempts_id_payment_order_id UNIQUE (id, payment_order_id),
    CONSTRAINT fk_payment_attempts_payment_orders FOREIGN KEY (payment_order_id, provider)
        REFERENCES payment_orders(id, provider) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT ck_payment_attempts_accepted CHECK (NOT is_accepted OR status = 'CAPTURED'),
    CONSTRAINT ck_payment_attempts_failure CHECK (status = 'FAILED' OR (failure_code IS NULL AND failure_reason IS NULL)),
    CONSTRAINT ck_payment_attempts_capture CHECK (captured_at IS NULL OR status = 'CAPTURED'),
    CONSTRAINT ck_payment_attempts_time CHECK (captured_at >= authorized_at),
    CONSTRAINT ck_payment_attempts_last CHECK ((last_reconciliation_at IS NULL) = (reconciliation_attempt_count = 0)),
    CONSTRAINT ck_payment_attempts_next CHECK (next_reconciliation_at IS NULL OR status <> 'CAPTURED')
);
CREATE INDEX idx_payment_attempts_parent ON payment_attempts (payment_order_id);
CREATE INDEX idx_payment_attempts_reconcile ON payment_attempts (next_reconciliation_at) WHERE status IN ('PENDING', 'AUTHORIZED', 'FAILED') AND next_reconciliation_at IS NOT NULL;
GRANT SELECT, INSERT, UPDATE ON payment_attempts TO payment_runtime;

CREATE UNIQUE INDEX uq_accepted_capture ON payment_attempts (payment_order_id) WHERE is_accepted;

CREATE TABLE payment_events (
    id uuid NOT NULL,
    payment_order_id uuid NOT NULL,
    payment_attempt_id uuid,
    event_key varchar(255) NOT NULL CHECK (btrim(event_key) <> ''),
    event_type varchar(50) NOT NULL,
    event_source varchar(30) NOT NULL CHECK (event_source IN ('INTERNAL_API', 'PROVIDER_API', 'CHECKOUT_VERIFICATION', 'WEBHOOK', 'RECONCILIATION', 'SYSTEM', 'OPERATOR')),
    previous_status varchar(30),
    new_status varchar(30),
    event_details jsonb CHECK (jsonb_typeof(event_details) = 'object'),
    request_id varchar(100) NOT NULL CHECK (btrim(request_id) <> ''),
    occurred_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_payment_events PRIMARY KEY (id),
    CONSTRAINT uq_payment_events_event_key UNIQUE (event_key),
    CONSTRAINT fk_payment_events_payment_orders FOREIGN KEY (payment_order_id)
        REFERENCES payment_orders(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_payment_events_payment_attempts FOREIGN KEY (payment_attempt_id, payment_order_id)
        REFERENCES payment_attempts(id, payment_order_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT ck_payment_events_scope CHECK (CASE WHEN payment_attempt_id IS NULL THEN
        event_type IN ('PROVIDER_ORDER_INITIATED', 'PROVIDER_ORDER_CREATING', 'PROVIDER_ORDER_CREATED',
                       'PROVIDER_ORDER_CREATION_FAILED', 'PROVIDER_ORDER_CREATION_UNKNOWN',
                       'PROVIDER_ORDER_RECONCILED', 'PROVIDER_ORDER_PAID')
        ELSE event_type IN ('PAYMENT_DISCOVERED', 'PAYMENT_AUTHORIZED', 'PAYMENT_FAILED',
                         'PAYMENT_CAPTURED', 'PAYMENT_LATE_RECOVERY', 'PAYMENT_ACCEPTED',
                         'DUPLICATE_CAPTURE_DETECTED', 'PAYMENT_AMOUNT_MISMATCH', 'PAYMENT_CURRENCY_MISMATCH') END),
    CONSTRAINT ck_payment_events_transition CHECK (previous_status IS NULL OR (new_status IS NOT NULL AND previous_status <> new_status)),
    CONSTRAINT ck_payment_events_previous_status CHECK (CASE WHEN payment_attempt_id IS NULL THEN previous_status IN ('INITIATED', 'CREATING', 'CREATED', 'UNKNOWN', 'FAILED', 'PAID')
        ELSE previous_status IN ('PENDING', 'AUTHORIZED', 'CAPTURED', 'FAILED') END),
    CONSTRAINT ck_payment_events_new_status CHECK (CASE WHEN payment_attempt_id IS NULL THEN new_status IN ('INITIATED', 'CREATING', 'CREATED', 'UNKNOWN', 'FAILED', 'PAID')
        ELSE new_status IN ('PENDING', 'AUTHORIZED', 'CAPTURED', 'FAILED') END)
);
CREATE INDEX idx_payment_events_parent ON payment_events (payment_order_id, created_at DESC, id DESC);
CREATE INDEX idx_payment_events_attempt ON payment_events (payment_attempt_id, created_at DESC, id DESC);
CREATE INDEX idx_payment_events_request ON payment_events (request_id);
GRANT SELECT, INSERT ON payment_events TO payment_runtime;

CREATE TABLE webhook_events (
    id uuid NOT NULL,
    provider varchar(30) NOT NULL CHECK (provider = 'RAZORPAY'),
    provider_event_id varchar(255) NOT NULL CHECK (btrim(provider_event_id) <> ''),
    event_type varchar(100) NOT NULL CHECK (btrim(event_type) <> ''),
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    request_id varchar(100) NOT NULL CHECK (btrim(request_id) <> ''),
    status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PROCESSING', 'FAILED', 'PROCESSED', 'IGNORED')),
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    next_attempt_at timestamptz DEFAULT CURRENT_TIMESTAMP,
    last_attempt_at timestamptz,
    last_error_code varchar(100),
    locked_until timestamptz,
    processed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT pk_webhook_events PRIMARY KEY (id),
    CONSTRAINT uq_webhook_events_provider_provider_event_id UNIQUE (provider, provider_event_id),
    CONSTRAINT ck_webhook_events_schedule CHECK ((status = 'PENDING') = (next_attempt_at IS NOT NULL)),
    CONSTRAINT ck_webhook_events_attempt CHECK ((attempt_count = 0) = (last_attempt_at IS NULL) AND (status = 'PENDING' OR attempt_count > 0)),
    CONSTRAINT ck_webhook_events_lease CHECK ((status = 'PROCESSING') = (locked_until IS NOT NULL)),
    CONSTRAINT ck_webhook_events_completion CHECK ((status = 'PROCESSED') = (processed_at IS NOT NULL))
);
GRANT SELECT, INSERT, UPDATE ON webhook_events TO payment_runtime;

CREATE TABLE financial_transactions (
    id uuid NOT NULL,
    payment_attempt_id uuid NOT NULL,
    order_id uuid NOT NULL,
    transaction_key varchar(255) NOT NULL CHECK (btrim(transaction_key) <> ''),
    transaction_type varchar(50) NOT NULL CHECK (transaction_type IN ('PAYMENT_CAPTURE', 'UNEXPECTED_CAPTURE', 'GATEWAY_FEE_ADJUSTMENT', 'REFUND', 'CHARGEBACK', 'FINANCIAL_CORRECTION')),
    related_transaction_id uuid,
    transaction_source varchar(30) NOT NULL CHECK (transaction_source IN ('CHECKOUT_VERIFICATION', 'WEBHOOK', 'RECONCILIATION', 'PROVIDER_API', 'OPERATOR', 'SYSTEM')),
    occurred_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_financial_transactions PRIMARY KEY (id),
    CONSTRAINT uq_financial_transactions_transaction_key UNIQUE (transaction_key),
    CONSTRAINT fk_financial_transactions_payment_attempts FOREIGN KEY (payment_attempt_id)
        REFERENCES payment_attempts(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_financial_transactions_financial_transactions FOREIGN KEY (related_transaction_id)
        REFERENCES financial_transactions(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT ck_financial_transactions_original CHECK ((related_transaction_id IS NULL) = (transaction_type IN ('PAYMENT_CAPTURE', 'UNEXPECTED_CAPTURE'))),
    CONSTRAINT ck_financial_transactions_self CHECK (related_transaction_id <> id)
);
GRANT SELECT, INSERT ON financial_transactions TO payment_runtime;

CREATE TABLE financial_entries (
    id uuid NOT NULL,
    financial_transaction_id uuid NOT NULL,
    entry_type varchar(50) NOT NULL CHECK (entry_type IN ('CUSTOMER_PAYMENT', 'CONTRIBUTOR_ENTITLEMENT', 'PLATFORM_COMMISSION', 'ESTIMATED_GATEWAY_FEE', 'ESTIMATED_GATEWAY_TAX', 'ACTUAL_GATEWAY_FEE', 'ACTUAL_GATEWAY_TAX')),
    amount_in_minor_units bigint NOT NULL,
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_financial_entries PRIMARY KEY (id),
    CONSTRAINT uq_financial_entry_component UNIQUE (financial_transaction_id, entry_type, currency),
    CONSTRAINT fk_financial_entries_financial_transactions FOREIGN KEY (financial_transaction_id)
        REFERENCES financial_transactions(id) ON UPDATE RESTRICT ON DELETE RESTRICT
);
GRANT SELECT, INSERT ON financial_entries TO payment_runtime;

CREATE TABLE outbox_events (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    event_type varchar(50) NOT NULL CHECK (event_type IN ('PAYMENT_SUCCESSFUL', 'PAYMENT_FAILED')),
    event_key varchar(255) NOT NULL CHECK (btrim(event_key) <> ''),
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'PROCESSING', 'FAILED', 'DELIVERED')),
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    next_attempt_at timestamptz DEFAULT CURRENT_TIMESTAMP,
    last_attempt_at timestamptz,
    last_error_code varchar(100),
    locked_until timestamptz,
    delivered_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    CONSTRAINT uq_outbox_events_event_key UNIQUE (event_key),
    CONSTRAINT ck_outbox_events_schedule CHECK ((status = 'PENDING') = (next_attempt_at IS NOT NULL)),
    CONSTRAINT ck_outbox_events_attempt CHECK ((attempt_count = 0) = (last_attempt_at IS NULL) AND (status = 'PENDING' OR attempt_count > 0)),
    CONSTRAINT ck_outbox_events_lease CHECK ((status = 'PROCESSING') = (locked_until IS NOT NULL)),
    CONSTRAINT ck_outbox_events_completion CHECK ((status = 'DELIVERED') = (delivered_at IS NOT NULL))
);
GRANT SELECT, INSERT, UPDATE ON outbox_events TO payment_runtime;

CREATE TABLE idempotency_keys (
    id uuid NOT NULL,
    idempotency_key uuid NOT NULL,
    operation varchar(64) NOT NULL CHECK (operation IN ('CREATE_PAYMENT_ORDER', 'RETRY_PAYMENT')),
    payment_order_id uuid NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'PROCESSING' CHECK (status IN ('PROCESSING', 'COMPLETED', 'FAILED')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CONSTRAINT pk_idempotency_keys PRIMARY KEY (id),
    CONSTRAINT uq_idempotency_keys_operation_idempotency_key UNIQUE (operation, idempotency_key),
    CONSTRAINT fk_idempotency_keys_payment_orders FOREIGN KEY (payment_order_id)
        REFERENCES payment_orders(id) ON UPDATE RESTRICT ON DELETE RESTRICT
);
CREATE INDEX idx_idempotency_keys_parent ON idempotency_keys (payment_order_id);
GRANT SELECT, INSERT, UPDATE ON idempotency_keys TO payment_runtime;

-- Only a processing retry reserves the aggregate. Completed operations remain permanent.
CREATE UNIQUE INDEX uq_payment_retry_processing ON idempotency_keys (payment_order_id)
    WHERE operation = 'RETRY_PAYMENT' AND status = 'PROCESSING' AND payment_order_id IS NOT NULL;
