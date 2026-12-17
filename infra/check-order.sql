-- All fixtures are rolled back. Run against a freshly migrated test database.
BEGIN;
SET LOCAL app.reason = 'Schema contract check';
DO $$
DECLARE
    item_id uuid := gen_random_uuid();
    config_id uuid := gen_random_uuid();
    business_id uuid := gen_random_uuid();
    aggregate_id uuid := gen_random_uuid();
BEGIN
    INSERT INTO appreciation_items (id, name, icon, price_in_paise)
        VALUES (item_id, 'Test Tea', '🍵', 10000);
    INSERT INTO commission_configs (id, commission_rate_bps, effective_from)
        VALUES (config_id, 1000, CURRENT_TIMESTAMP);
    INSERT INTO orders (id, contributor_id, appreciation_item_id, item_name_snapshot,
        item_price_in_paise, commission_config_id, commission_rate_bps, commission_amount_in_paise,
        contributor_entitlement_in_paise, estimated_gateway_fee_in_paise,
        estimated_gateway_tax_in_paise, total_payable_in_paise, expires_at, payment_account_id)
        VALUES (business_id, gen_random_uuid(), item_id, 'Test Tea', 10000, config_id,
                1000, 1000, 9000, 205, 37, 10242, CURRENT_TIMESTAMP + interval '30 minutes', gen_random_uuid());
    BEGIN
        UPDATE orders SET payment_account_id = gen_random_uuid() WHERE id = business_id;
        RAISE EXCEPTION 'Payment destination changed';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    UPDATE orders SET payment_order_id = aggregate_id, last_applied_payment_revision = 2 WHERE id = business_id;
    BEGIN
        UPDATE orders SET payment_order_id = NULL WHERE id = business_id;
        RAISE EXCEPTION 'Association cleared';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE orders SET last_applied_payment_revision = 1 WHERE id = business_id;
        RAISE EXCEPTION 'Revision decreased';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO processed_events (event_id, event_type, order_id, event_version, payload_hash)
            VALUES (gen_random_uuid(), 'PAYMENT_SUCCESSFUL', business_id, 1, decode('00', 'hex'));
        RAISE EXCEPTION 'Invalid fingerprint accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    INSERT INTO processed_events (event_id, event_type, order_id, event_version, payload_hash)
        VALUES (gen_random_uuid(), 'PAYMENT_SUCCESSFUL', business_id, 1, sha256('test'::bytea));
    IF NOT EXISTS (SELECT FROM audit_logs WHERE entity_id = business_id
                   AND new_values ->> 'payment_order_id' = aggregate_id::text) THEN
        RAISE EXCEPTION 'Missing association audit';
    END IF;
END;
$$;
ROLLBACK;
