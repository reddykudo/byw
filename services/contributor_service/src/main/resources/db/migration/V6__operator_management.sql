-- Retain V3 redaction and existing audit triggers. No generic table write grants.
GRANT INSERT (id, full_name, username, email_encrypted, email_lookup_hash,
    primary_phone_encrypted, primary_phone_lookup_hash, secondary_phone_encrypted, category_id),
    UPDATE (full_name, category_id, status) ON contributors TO contributor_runtime;
GRANT INSERT (id, contributor_id, profile_picture_key, biography) ON contributor_profiles TO contributor_runtime;
GRANT INSERT (id, contributor_id, password_hash) ON contributor_credentials TO contributor_runtime;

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
    IF session_user = 'contributor_runtime' THEN
        actor_kind := nullif(current_setting('app.actor_type', true), '');
        actor_identity := nullif(current_setting('app.actor_id', true), '');
        IF actor_kind = 'OPERATOR' THEN
            IF actor_identity IS NULL OR actor_identity !~ '^[a-zA-Z][a-zA-Z0-9._-]{0,63}$'
                OR TG_TABLE_NAME NOT IN ('contributors','contributor_profiles','contributor_credentials')
                OR change_reason IS NULL OR change_reason NOT LIKE 'gcm:%'
                OR nullif(current_setting('app.request_id', true), '') IS NULL THEN
                RAISE EXCEPTION 'Operator audit context required';
            END IF;
        ELSIF TG_OP = 'INSERT' AND TG_TABLE_NAME IN ('contributors','contributor_profiles','contributor_credentials') THEN
            RAISE EXCEPTION 'Operator onboarding required';
        ELSIF actor_kind IS NULL OR actor_identity IS NULL THEN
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
    -- Record sensitive changes as flags. Never copy credentials, contact data or profile text.
    IF TG_OP = 'UPDATE' THEN
        FOREACH field_name IN ARRAY string_to_array(TG_ARGV[2], ' ') LOOP
            IF (before_row -> field_name) IS DISTINCT FROM (after_row -> field_name) THEN
                changed_fields := changed_fields || jsonb_build_object(
                    CASE field_name
                        WHEN 'password_hash' THEN 'password_changed'
                        WHEN 'primary_phone_lookup_hash' THEN 'primary_phone_changed'
                        WHEN 'email_lookup_hash' THEN 'email_changed'
                        WHEN 'secondary_phone_encrypted' THEN 'secondary_phone_changed'
                        WHEN 'profile_picture_key' THEN 'picture_changed'
                        ELSE field_name || '_changed'
                    END, true);
            END IF;
        END LOOP;
    END IF;
    IF session_user = 'contributor_runtime' AND TG_TABLE_NAME = 'contributors' THEN
        IF TG_OP = 'INSERT' AND after_row ->> 'status' <> 'INACTIVE' THEN
            RAISE EXCEPTION 'Contributor must begin inactive';
        END IF;
        IF TG_OP = 'UPDATE' AND changed_fields ?| ARRAY['status','full_name_changed','category_id']
            AND actor_kind <> 'OPERATOR' THEN
            RAISE EXCEPTION 'Operator required';
        END IF;
    END IF;
    IF change_reason IS NULL AND TG_OP = 'UPDATE' AND (
        changed_fields ?| ARRAY['deleted_at', 'username_changed', 'email_changed', 'primary_phone_changed']
        OR (actor_kind = 'OPERATOR' AND changed_fields ? 'password_changed')
        OR (changed_fields ? 'status' AND (after_row ->> 'status' IN ('BLOCKED', 'ACTIVE')
            OR before_row ->> 'status' = 'BLOCKED'))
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
