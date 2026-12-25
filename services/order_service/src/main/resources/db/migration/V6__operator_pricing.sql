-- Retain V3 audit behavior outside pricing. No direct table write grants.
CREATE OR REPLACE FUNCTION audit_change() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER
SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    actor_kind text := 'OPERATOR';
    actor_identity text := session_user;
    change_reason text := nullif(btrim(current_setting('app.reason', true)), '');
    before_row jsonb;
    after_row jsonb;
    previous_fields jsonb := '{}';
    changed_fields jsonb := '{}';
    field_name text;
BEGIN
    IF session_user = 'order_runtime' THEN
        actor_kind := nullif(current_setting('app.actor_type', true), '');
        actor_identity := nullif(current_setting('app.actor_id', true), '');
        IF TG_TABLE_NAME IN ('appreciation_items','commission_configs') THEN
            IF actor_kind IS DISTINCT FROM 'OPERATOR' OR actor_identity IS NULL OR change_reason IS NULL
               OR nullif(current_setting('app.request_id', true), '') IS NULL THEN
                RAISE EXCEPTION 'Catalogue operator context required';
            END IF;
        ELSIF actor_kind IS NULL OR actor_kind = 'OPERATOR' OR actor_identity IS NULL THEN
            RAISE EXCEPTION 'Service audit context required';
        END IF;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        before_row := to_jsonb(OLD);
    END IF;
    after_row := to_jsonb(NEW);
    FOREACH field_name IN ARRAY string_to_array(TG_ARGV[1], ' ') LOOP
        IF (before_row -> field_name) IS DISTINCT FROM (after_row -> field_name) THEN
            previous_fields := previous_fields || jsonb_build_object(field_name, before_row -> field_name);
            changed_fields := changed_fields || jsonb_build_object(field_name, after_row -> field_name);
        END IF;
    END LOOP;
    IF change_reason IS NULL AND (
        TG_TABLE_NAME = 'commission_configs' OR
        (TG_TABLE_NAME = 'appreciation_items' AND changed_fields ?| ARRAY['price_in_paise', 'is_active', 'deleted_at'])
    ) THEN
        RAISE EXCEPTION 'Operator reason required';
    END IF;
    IF TG_OP = 'UPDATE' AND changed_fields = '{}' THEN
        RETURN NULL;
    END IF;
    INSERT INTO public.audit_logs (entity_type, entity_id, action, actor_type, actor_id,
                                   old_values, new_values, reason, request_id)
    VALUES (TG_ARGV[0], NEW.id, TG_OP, actor_kind, actor_identity,
            CASE WHEN TG_OP = 'UPDATE' THEN previous_fields END, changed_fields,
            change_reason, nullif(current_setting('app.request_id', true), ''));
    RETURN NULL;
END;
$$;

CREATE FUNCTION operator_item(item_id uuid, expected_version bigint, item_name text, item_icon text,
                              price bigint, active boolean) RETURNS uuid
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
BEGIN
    -- Checkout locks the item before taking the commission lock. Serialize the item cap separately.
    PERFORM pg_advisory_xact_lock(10002);
    IF active AND (SELECT count(*) FROM public.appreciation_items
                   WHERE is_active AND deleted_at IS NULL AND id <> item_id) >= 20 THEN
        RETURN NULL;
    END IF;
    IF expected_version IS NULL THEN
        INSERT INTO public.appreciation_items(id,name,icon,price_in_paise,is_active)
        VALUES (item_id,item_name,item_icon,price,active);
    ELSE
        UPDATE public.appreciation_items
        SET name=item_name, icon=item_icon, price_in_paise=price, is_active=active,
            version=version+1, updated_at=clock_timestamp()
        WHERE id=item_id AND deleted_at IS NULL AND version=expected_version
          AND (name,icon,price_in_paise,is_active) IS DISTINCT FROM (item_name,item_icon,price,active);
        IF NOT FOUND THEN RETURN NULL; END IF;
    END IF;
    RETURN item_id;
END;
$$;

CREATE FUNCTION operator_commission(expected_id uuid, rate integer) RETURNS uuid
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    previous public.commission_configs%ROWTYPE;
    started timestamptz;
    new_id uuid := gen_random_uuid();
BEGIN
    PERFORM pg_advisory_xact_lock(10001);
    SELECT * INTO previous FROM public.commission_configs WHERE is_active FOR UPDATE;
    IF previous.id IS DISTINCT FROM expected_id OR previous.commission_rate_bps = rate THEN
        RETURN NULL;
    END IF;
    started := clock_timestamp();
    IF previous.id IS NOT NULL THEN
        IF started <= previous.effective_from THEN RETURN NULL; END IF;
        UPDATE public.commission_configs SET is_active=false, effective_until=started,
            updated_at=started, version=version+1 WHERE id=previous.id;
    END IF;
    INSERT INTO public.commission_configs(id,commission_rate_bps,effective_from)
        VALUES (new_id,rate,started);
    RETURN new_id;
END;
$$;

REVOKE ALL ON FUNCTION operator_item(uuid,bigint,text,text,bigint,boolean),
    operator_commission(uuid,integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION operator_item(uuid,bigint,text,text,bigint,boolean),
    operator_commission(uuid,integer) TO order_runtime;
