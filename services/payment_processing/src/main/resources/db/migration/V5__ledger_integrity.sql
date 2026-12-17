-- P05/P06 headers and entries are a single append. The application writes both
-- at the top level of one transaction. Check the timestamp as well as the wrapping xid.
CREATE FUNCTION require_open_ledger_header() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM financial_transactions
        WHERE id = NEW.financial_transaction_id
          AND xmin = pg_current_xact_id()::xid AND created_at = transaction_timestamp()
    ) THEN
        RAISE EXCEPTION 'Entries must be inserted with their ledger header' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER require_open_ledger_header BEFORE INSERT ON financial_entries
    FOR EACH ROW EXECUTE FUNCTION require_open_ledger_header();

-- Use the existing unique transaction key to serialize duplicate capture records.
CREATE FUNCTION check_ledger_header() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE
    header financial_transactions%ROWTYPE;
    attempt payment_attempts%ROWTYPE;
    aggregate_order payment_orders%ROWTYPE;
    components jsonb;
    expected_key text;
BEGIN
    IF TG_TABLE_NAME = 'financial_entries' THEN
        SELECT * INTO STRICT header FROM financial_transactions WHERE id = NEW.financial_transaction_id;
    ELSE
        header := NEW;
    END IF;
    SELECT * INTO STRICT attempt FROM payment_attempts WHERE id = header.payment_attempt_id;
    SELECT * INTO STRICT aggregate_order FROM payment_orders WHERE id = attempt.payment_order_id;
    IF header.order_id <> aggregate_order.order_id OR attempt.status <> 'CAPTURED' THEN
        RAISE EXCEPTION 'Ledger order or attempt mismatch' USING ERRCODE = '23514';
    END IF;

    IF EXISTS (
        SELECT FROM financial_entries
        WHERE financial_transaction_id = header.id AND currency <> attempt.currency
    ) THEN
        RAISE EXCEPTION 'Ledger currency mismatch' USING ERRCODE = '23514';
    END IF;

    SELECT jsonb_object_agg(entry_type, amount_in_minor_units) INTO components
    FROM financial_entries WHERE financial_transaction_id = header.id;
    IF components IS NULL THEN
        RAISE EXCEPTION 'Ledger entries required' USING ERRCODE = '23514';
    END IF;

    IF header.transaction_type IN ('PAYMENT_CAPTURE', 'UNEXPECTED_CAPTURE') THEN
        expected_key := CASE WHEN attempt.is_accepted THEN 'CAPTURE:' ELSE 'UNEXPECTED_CAPTURE:' END || attempt.id::text;
        IF header.transaction_key <> expected_key
           OR (header.transaction_type = 'PAYMENT_CAPTURE') <> attempt.is_accepted
           OR (components ->> 'CUSTOMER_PAYMENT')::bigint IS DISTINCT FROM attempt.amount_in_paise
           OR (components ->> 'ACTUAL_GATEWAY_FEE')::bigint < 0
           OR (components ->> 'ACTUAL_GATEWAY_TAX')::bigint < 0 THEN
            RAISE EXCEPTION 'Invalid capture ledger' USING ERRCODE = '23514';
        END IF;
        IF attempt.is_accepted THEN
            IF aggregate_order.status <> 'PAID' OR attempt.currency <> 'INR'
               OR attempt.amount_in_paise <> aggregate_order.amount_in_paise
               OR (components ->> 'CONTRIBUTOR_ENTITLEMENT')::bigint IS DISTINCT FROM aggregate_order.contributor_entitlement_in_paise
               OR (components ->> 'PLATFORM_COMMISSION')::bigint IS DISTINCT FROM aggregate_order.commission_amount_in_paise
               OR (components ->> 'ESTIMATED_GATEWAY_FEE')::bigint IS DISTINCT FROM aggregate_order.estimated_gateway_fee_in_paise
               OR (components ->> 'ESTIMATED_GATEWAY_TAX')::bigint IS DISTINCT FROM aggregate_order.estimated_gateway_tax_in_paise THEN
                RAISE EXCEPTION 'Capture differs from immutable pricing' USING ERRCODE = '23514';
            END IF;
        ELSIF components - ARRAY['CUSTOMER_PAYMENT','ACTUAL_GATEWAY_FEE','ACTUAL_GATEWAY_TAX'] <> '{}'::jsonb THEN
            RAISE EXCEPTION 'Unexpected capture cannot credit earnings' USING ERRCODE = '23514';
        END IF;
        RETURN NULL;
    END IF;

    IF NOT EXISTS (
        SELECT FROM financial_transactions original
        WHERE original.id = header.related_transaction_id
          AND original.payment_attempt_id = header.payment_attempt_id AND original.order_id = header.order_id
          AND original.transaction_type IN ('PAYMENT_CAPTURE', 'UNEXPECTED_CAPTURE')
    ) THEN
        RAISE EXCEPTION 'Adjustment requires original capture' USING ERRCODE = '23514';
    END IF;
    IF header.transaction_type = 'GATEWAY_FEE_ADJUSTMENT'
       AND components - ARRAY['ACTUAL_GATEWAY_FEE','ACTUAL_GATEWAY_TAX'] <> '{}'::jsonb THEN
        RAISE EXCEPTION 'Fee adjustment contains unrelated entries' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER validate_ledger_header AFTER INSERT ON financial_transactions
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_ledger_header();


-- Recheck after entries as well, including when a caller forces the header constraint early.
CREATE CONSTRAINT TRIGGER validate_ledger_entries AFTER INSERT ON financial_entries
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_ledger_header();

-- A recorded unexpected capture cannot be reclassified into a second financial effect.
CREATE FUNCTION require_capture_ledger() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE
    expected_key text;
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.status = 'CAPTURED' AND OLD.is_accepted <> NEW.is_accepted THEN
        RAISE EXCEPTION 'Capture classification is final' USING ERRCODE = '23514';
    END IF;
    expected_key := CASE WHEN NEW.is_accepted THEN 'CAPTURE:' ELSE 'UNEXPECTED_CAPTURE:' END || NEW.id::text;
    IF NOT EXISTS (
        SELECT FROM financial_transactions
        WHERE transaction_key = expected_key AND payment_attempt_id = NEW.id
          AND transaction_type = CASE WHEN NEW.is_accepted THEN 'PAYMENT_CAPTURE' ELSE 'UNEXPECTED_CAPTURE' END
    ) THEN
        RAISE EXCEPTION 'Captured payment requires matching ledger' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER validate_captured_attempt AFTER INSERT OR UPDATE ON payment_attempts
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
    WHEN (NEW.status = 'CAPTURED') EXECUTE FUNCTION require_capture_ledger();
