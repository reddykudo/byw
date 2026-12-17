CREATE TABLE contributor_payment_accounts (
    id uuid PRIMARY KEY CHECK (substr(id::text, 15, 1) = '4' AND substr(id::text, 20, 1) IN ('8','9','a','b')),
    contributor_id uuid NOT NULL REFERENCES contributors(id) ON DELETE RESTRICT,
    account_holder_name_encrypted bytea NOT NULL CHECK (octet_length(account_holder_name_encrypted) > 33),
    account_number_encrypted bytea NOT NULL CHECK (octet_length(account_number_encrypted) > 33),
    account_number_last_four varchar(4) NOT NULL CHECK (account_number_last_four ~ '^[0-9]{4}$'),
    ifsc_code varchar(11) NOT NULL CHECK (ifsc_code ~ '^[A-Z]{4}0[A-Z0-9]{6}$'),
    bank_name varchar(100) CHECK (btrim(bank_name) <> ''),
    verification_status varchar(20) NOT NULL DEFAULT 'PENDING'
        CHECK (verification_status IN ('PENDING','VERIFIED','REJECTED')),
    status varchar(20) NOT NULL DEFAULT 'INACTIVE' CHECK (status IN ('INACTIVE','ACTIVE','BLOCKED')),
    verified_at timestamptz,
    activated_at timestamptz,
    deactivated_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at timestamptz,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CHECK ((verification_status = 'VERIFIED') = (verified_at IS NOT NULL)),
    CHECK (verification_status <> 'REJECTED' OR status = 'INACTIVE'),
    CHECK (status <> 'ACTIVE' OR (verification_status = 'VERIFIED' AND activated_at IS NOT NULL
        AND deactivated_at IS NULL AND deleted_at IS NULL))
);
CREATE UNIQUE INDEX uq_payment_account_active ON contributor_payment_accounts(contributor_id)
    WHERE status = 'ACTIVE' AND deleted_at IS NULL;
CREATE INDEX idx_payment_account_history ON contributor_payment_accounts(contributor_id, created_at DESC, id DESC);

-- Runtime can neither read ciphertext nor edit bank details, owners or history.
GRANT SELECT (id, contributor_id, account_number_last_four, ifsc_code, bank_name, verification_status,
              status, verified_at, activated_at, deactivated_at, created_at, updated_at, deleted_at, version),
      INSERT (id, contributor_id, account_holder_name_encrypted, account_number_encrypted,
              account_number_last_four, ifsc_code, created_at, updated_at),
      UPDATE (verification_status, status, verified_at, activated_at, deactivated_at, updated_at, version)
    ON contributor_payment_accounts TO contributor_runtime;

-- V3 intentionally forbids operator context on all other tables. Only this trigger accepts
-- an authenticated operator for runtime updates. Never serialize the entire row.
CREATE FUNCTION audit_payment_account() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER
SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    actor text := current_setting('app.actor_type', true);
    identity_value text := nullif(btrim(current_setting('app.actor_id', true)), '');
    change_reason text := nullif(btrim(current_setting('app.reason', true)), '');
    previous_fields jsonb;
BEGIN
    IF session_user <> 'contributor_runtime' THEN
        actor := 'OPERATOR';
        identity_value := session_user;
    ELSIF TG_OP = 'INSERT' THEN
        IF actor IS DISTINCT FROM 'CONTRIBUTOR' OR identity_value IS DISTINCT FROM NEW.contributor_id::text THEN
            RAISE EXCEPTION 'Contributor context required';
        END IF;
        change_reason := NULL;
    ELSIF actor IS DISTINCT FROM 'OPERATOR' OR identity_value IS NULL THEN
        RAISE EXCEPTION 'Operator context required';
    END IF;
    IF TG_OP = 'INSERT' AND (NEW.status <> 'INACTIVE' OR NEW.verification_status <> 'PENDING') THEN
        RAISE EXCEPTION 'New accounts must await verification';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF change_reason IS NULL THEN RAISE EXCEPTION 'Operator reason required'; END IF;
        previous_fields := jsonb_build_object('status', OLD.status, 'verificationStatus', OLD.verification_status);
    END IF;
    INSERT INTO public.audit_logs(entity_type, entity_id, action, actor_type, actor_id, old_values, new_values, reason, request_id)
    VALUES ('PAYMENT_ACCOUNT', NEW.id, TG_OP, actor, identity_value, previous_fields,
            jsonb_build_object('status', NEW.status, 'verificationStatus', NEW.verification_status),
            change_reason, nullif(current_setting('app.request_id', true), ''));
    RETURN NULL;
END;
$$;
CREATE TRIGGER audit_payment_accounts AFTER INSERT OR UPDATE ON contributor_payment_accounts
    FOR EACH ROW EXECUTE FUNCTION audit_payment_account();


-- Changing the destination requires a new row even during manual maintenance.
CREATE FUNCTION protect_payment_account() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' THEN
        RAISE EXCEPTION 'Payment account history is permanent';
    END IF;
    IF NEW.id <> OLD.id OR NEW.contributor_id <> OLD.contributor_id
       OR NEW.account_number_encrypted <> OLD.account_number_encrypted
       OR NEW.account_holder_name_encrypted <> OLD.account_holder_name_encrypted
       OR NEW.account_number_last_four <> OLD.account_number_last_four OR NEW.ifsc_code <> OLD.ifsc_code THEN
        RAISE EXCEPTION 'Payment account details are immutable';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protect_payment_account_details BEFORE UPDATE OR DELETE ON contributor_payment_accounts
    FOR EACH ROW EXECUTE FUNCTION protect_payment_account();
CREATE TRIGGER protect_payment_account_history BEFORE TRUNCATE ON contributor_payment_accounts
    FOR EACH STATEMENT EXECUTE FUNCTION protect_payment_account();
