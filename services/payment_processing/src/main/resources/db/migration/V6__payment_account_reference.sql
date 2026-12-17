-- Older orders have no provable destination. Keep them reconcilable without guessing one.
ALTER TABLE payment_orders ADD COLUMN payment_account_id uuid;
ALTER TABLE payment_orders ADD CONSTRAINT ck_payment_orders_account_v4 CHECK (
    substr(payment_account_id::text, 15, 1) = '4' AND substr(payment_account_id::text, 20, 1) IN ('8','9','a','b')
);

CREATE FUNCTION protect_payment_account_reference() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' AND NEW.payment_account_id IS NULL THEN
        RAISE EXCEPTION 'A new payment order requires a payment account' USING ERRCODE = '23502';
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.payment_account_id IS DISTINCT FROM OLD.payment_account_id THEN
        RAISE EXCEPTION 'Payment account reference is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protect_payment_account_reference BEFORE INSERT OR UPDATE ON payment_orders
    FOR EACH ROW EXECUTE FUNCTION protect_payment_account_reference();
