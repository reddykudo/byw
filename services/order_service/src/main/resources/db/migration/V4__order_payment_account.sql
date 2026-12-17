-- Older orders have no provable destination. Keep them reconcilable without guessing one.
ALTER TABLE orders ADD COLUMN payment_account_id uuid;
ALTER TABLE orders ADD CONSTRAINT ck_order_payment_account_v4 CHECK (
    substr(payment_account_id::text, 15, 1) = '4' AND substr(payment_account_id::text, 20, 1) IN ('8','9','a','b')
);

CREATE FUNCTION protect_order_payment_account() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' AND NEW.payment_account_id IS NULL THEN
        RAISE EXCEPTION 'A new order requires a payment account' USING ERRCODE = '23502';
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.payment_account_id IS DISTINCT FROM OLD.payment_account_id THEN
        RAISE EXCEPTION 'Order payment account is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER protect_order_payment_account BEFORE INSERT OR UPDATE ON orders
    FOR EACH ROW EXECUTE FUNCTION protect_order_payment_account();
