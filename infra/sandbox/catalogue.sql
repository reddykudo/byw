-- Initial sandbox fixtures only. Run with psql under an authorized individual Operator login.
-- Supply tea_price, dosa_price (paise), commission_bps and reason using -v.
\set ON_ERROR_STOP on
BEGIN;
SELECT set_config('app.reason', :'reason', true);
SELECT pg_advisory_xact_lock(10001);
LOCK TABLE appreciation_items IN SHARE ROW EXCLUSIVE MODE;
DO $$
BEGIN
    IF current_database() <> 'order_db' OR EXISTS (SELECT FROM commission_configs)
       OR EXISTS (SELECT FROM appreciation_items) THEN
        RAISE EXCEPTION 'Expected an empty sandbox Order catalogue';
    END IF;
END;
$$;

INSERT INTO appreciation_items (id, name, icon, price_in_paise)
VALUES (gen_random_uuid(), 'Tea', '🍵', :'tea_price'::bigint),
       (gen_random_uuid(), 'Dosa', '🥞', :'dosa_price'::bigint);
UPDATE appreciation_items SET is_active = true, version = version + 1, updated_at = clock_timestamp()
WHERE name IN ('Tea', 'Dosa');
INSERT INTO commission_configs (id, commission_rate_bps, effective_from)
VALUES (gen_random_uuid(), :'commission_bps'::integer, clock_timestamp());
COMMIT;
