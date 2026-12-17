BEGIN;
DO $$
DECLARE
    aggregate_id uuid := gen_random_uuid();
BEGIN
    INSERT INTO payment_orders (id, order_id, contributor_id, payment_account_id, provider, amount_in_paise,
        appreciation_amount_in_paise, commission_amount_in_paise, contributor_entitlement_in_paise,
        estimated_gateway_fee_in_paise, estimated_gateway_tax_in_paise, expires_at)
        VALUES (aggregate_id, gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), 'RAZORPAY', 10242,
                10000, 1000, 9000, 205, 37, CURRENT_TIMESTAMP + interval '30 minutes');
    BEGIN
        UPDATE payment_orders SET payment_account_id = gen_random_uuid() WHERE id = aggregate_id;
        RAISE EXCEPTION 'Payment account changed';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    UPDATE payment_orders SET payment_revision = 2, version = 5 WHERE id = aggregate_id;
    BEGIN
        UPDATE payment_orders SET payment_revision = 1 WHERE id = aggregate_id;
        RAISE EXCEPTION 'Revision decreased';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE payment_orders SET expires_at = expires_at + interval '1 minute' WHERE id = aggregate_id;
        RAISE EXCEPTION 'Expiry changed';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    BEGIN
        UPDATE payment_orders SET commission_amount_in_paise = 999,
            contributor_entitlement_in_paise = 9001 WHERE id = aggregate_id;
        RAISE EXCEPTION 'Balanced snapshot changed';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
    INSERT INTO idempotency_keys (id, idempotency_key, operation, payment_order_id)
        VALUES (gen_random_uuid(), gen_random_uuid(), 'RETRY_PAYMENT', aggregate_id);
    BEGIN
        INSERT INTO idempotency_keys (id, idempotency_key, operation, payment_order_id)
            VALUES (gen_random_uuid(), gen_random_uuid(), 'RETRY_PAYMENT', aggregate_id);
        RAISE EXCEPTION 'Concurrent processing retry accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    UPDATE idempotency_keys SET status = 'FAILED' WHERE payment_order_id = aggregate_id;
    INSERT INTO idempotency_keys (id, idempotency_key, operation, payment_order_id)
        VALUES (gen_random_uuid(), gen_random_uuid(), 'RETRY_PAYMENT', aggregate_id);
END;
$$;
ROLLBACK;
