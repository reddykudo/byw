-- An unexpected capture is still evidence, but cannot become an accepted payment.
CREATE FUNCTION protect_attempt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF (NEW.id, NEW.payment_order_id, NEW.provider, NEW.provider_payment_id,
            NEW.amount_in_paise, NEW.currency, NEW.created_at)
           IS DISTINCT FROM
           (OLD.id, OLD.payment_order_id, OLD.provider, OLD.provider_payment_id,
            OLD.amount_in_paise, OLD.currency, OLD.created_at)
           OR (OLD.is_accepted AND NOT NEW.is_accepted)
           OR (OLD.status = 'CAPTURED' AND NEW.status <> 'CAPTURED')
           OR (OLD.status <> 'PENDING' AND NEW.status = 'PENDING')
           OR (OLD.captured_at IS NOT NULL AND NEW.captured_at IS DISTINCT FROM OLD.captured_at)
           OR (OLD.authorized_at IS NOT NULL AND NEW.authorized_at IS DISTINCT FROM OLD.authorized_at)
           OR (OLD.payment_method IS NOT NULL AND NEW.payment_method IS DISTINCT FROM OLD.payment_method)
           OR NEW.verified_at < OLD.verified_at THEN
            RAISE EXCEPTION 'Attempt evidence cannot regress' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NEW.is_accepted AND NOT EXISTS (
        SELECT FROM payment_orders
        WHERE id = NEW.payment_order_id AND provider = NEW.provider
          AND provider_order_id IS NOT NULL
          AND amount_in_paise = NEW.amount_in_paise AND currency = NEW.currency
    ) THEN
        RAISE EXCEPTION 'Accepted payment must match aggregate' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER protect_attempt BEFORE INSERT OR UPDATE ON payment_attempts
    FOR EACH ROW EXECUTE FUNCTION protect_attempt();

-- Workers can change delivery state, never the evidence or event identity.
REVOKE UPDATE ON webhook_events, outbox_events, idempotency_keys FROM payment_runtime;
GRANT UPDATE (status, attempt_count, next_attempt_at, last_attempt_at, last_error_code,
              locked_until, processed_at, updated_at, version) ON webhook_events TO payment_runtime;
GRANT UPDATE (status, attempt_count, next_attempt_at, last_attempt_at, last_error_code,
              locked_until, delivered_at, updated_at, version) ON outbox_events TO payment_runtime;
GRANT UPDATE (status, updated_at, version) ON idempotency_keys TO payment_runtime;

CREATE FUNCTION reject_history_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Payment history is immutable';
END;
$$;

CREATE TRIGGER protect_events BEFORE UPDATE OR DELETE OR TRUNCATE ON payment_events
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER protect_transactions BEFORE UPDATE OR DELETE OR TRUNCATE ON financial_transactions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER protect_entries BEFORE UPDATE OR DELETE OR TRUNCATE ON financial_entries
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
