CREATE FUNCTION protect_payment_order() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id, NEW.order_id, NEW.contributor_id, NEW.provider, NEW.amount_in_paise,
           NEW.currency, NEW.appreciation_amount_in_paise, NEW.commission_amount_in_paise,
           NEW.contributor_entitlement_in_paise, NEW.estimated_gateway_fee_in_paise,
           NEW.estimated_gateway_tax_in_paise, NEW.expires_at, NEW.created_at)
       IS DISTINCT FROM
       ROW(OLD.id, OLD.order_id, OLD.contributor_id, OLD.provider, OLD.amount_in_paise,
           OLD.currency, OLD.appreciation_amount_in_paise, OLD.commission_amount_in_paise,
           OLD.contributor_entitlement_in_paise, OLD.estimated_gateway_fee_in_paise,
           OLD.estimated_gateway_tax_in_paise, OLD.expires_at, OLD.created_at) THEN
        RAISE EXCEPTION 'Payment snapshot is immutable' USING ERRCODE = '23514';
    END IF;
    IF OLD.provider_order_id IS NOT NULL AND NEW.provider_order_id IS DISTINCT FROM OLD.provider_order_id THEN
        RAISE EXCEPTION 'Provider association is immutable' USING ERRCODE = '23514';
    END IF;
    IF NEW.payment_revision < OLD.payment_revision THEN
        RAISE EXCEPTION 'Payment revision cannot decrease' USING ERRCODE = '23514';
    END IF;
    IF NEW.status <> OLD.status AND NOT (
        (OLD.status = 'INITIATED' AND NEW.status = 'CREATING') OR
        (OLD.status = 'CREATING' AND NEW.status IN ('CREATED', 'UNKNOWN', 'FAILED')) OR
        (OLD.status = 'UNKNOWN' AND NEW.status IN ('CREATED', 'CREATING', 'FAILED')) OR
        (OLD.status = 'FAILED' AND NEW.status = 'INITIATED') OR
        (OLD.status = 'CREATED' AND NEW.status = 'PAID')
    ) THEN
        RAISE EXCEPTION 'Invalid payment order transition' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER protect_payment_order BEFORE UPDATE ON payment_orders
    FOR EACH ROW EXECUTE FUNCTION protect_payment_order();
