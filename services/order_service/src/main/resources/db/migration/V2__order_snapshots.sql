CREATE FUNCTION protect_order() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id, NEW.contributor_id, NEW.appreciation_item_id, NEW.item_name_snapshot,
           NEW.item_price_in_paise, NEW.commission_config_id, NEW.commission_rate_bps,
           NEW.commission_amount_in_paise, NEW.contributor_entitlement_in_paise,
           NEW.estimated_gateway_fee_in_paise, NEW.estimated_gateway_tax_in_paise,
           NEW.total_payable_in_paise, NEW.currency, NEW.expires_at, NEW.created_at)
       IS DISTINCT FROM
       ROW(OLD.id, OLD.contributor_id, OLD.appreciation_item_id, OLD.item_name_snapshot,
           OLD.item_price_in_paise, OLD.commission_config_id, OLD.commission_rate_bps,
           OLD.commission_amount_in_paise, OLD.contributor_entitlement_in_paise,
           OLD.estimated_gateway_fee_in_paise, OLD.estimated_gateway_tax_in_paise,
           OLD.total_payable_in_paise, OLD.currency, OLD.expires_at, OLD.created_at) THEN
        RAISE EXCEPTION 'Order snapshot is immutable' USING ERRCODE = '23514';
    END IF;
    IF OLD.payment_order_id IS NOT NULL AND NEW.payment_order_id IS DISTINCT FROM OLD.payment_order_id THEN
        RAISE EXCEPTION 'Payment association is immutable' USING ERRCODE = '23514';
    END IF;
    IF NEW.last_applied_payment_revision < OLD.last_applied_payment_revision THEN
        RAISE EXCEPTION 'Payment revision cannot decrease' USING ERRCODE = '23514';
    END IF;
    IF OLD.status = 'SUCCESSFUL' AND
       (NEW.status, NEW.successful_payment_id, NEW.completed_at)
       IS DISTINCT FROM (OLD.status, OLD.successful_payment_id, OLD.completed_at) THEN
        RAISE EXCEPTION 'Successful order is final' USING ERRCODE = '23514';
    END IF;
    IF OLD.status = 'EXPIRED' AND NEW.status NOT IN ('EXPIRED', 'SUCCESSFUL') THEN
        RAISE EXCEPTION 'Expired orders cannot reopen' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER protect_order BEFORE UPDATE ON orders
    FOR EACH ROW EXECUTE FUNCTION protect_order();
