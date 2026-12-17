CREATE TABLE audit_logs (
    id uuid DEFAULT gen_random_uuid() CONSTRAINT pk_audit_logs PRIMARY KEY,
    entity_type varchar(50) NOT NULL CHECK (btrim(entity_type) <> ''),
    entity_id uuid NOT NULL,
    action varchar(50) NOT NULL CHECK (action IN ('INSERT', 'UPDATE', 'DELETE')),
    actor_type varchar(20) NOT NULL CHECK (actor_type IN ('OPERATOR', 'SYSTEM', 'CONTRIBUTOR')),
    actor_id varchar(100) NOT NULL CHECK (btrim(actor_id) <> ''),
    old_values jsonb CHECK (jsonb_typeof(old_values) = 'object'),
    new_values jsonb CHECK (jsonb_typeof(new_values) = 'object'),
    reason varchar(500),
    request_id varchar(100),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_audit_entity ON audit_logs (entity_type, entity_id, created_at DESC, id DESC);
CREATE INDEX idx_audit_actor ON audit_logs (actor_type, actor_id, created_at DESC, id DESC);

CREATE FUNCTION reject_audit_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Audit history is immutable';
END;
$$;
CREATE TRIGGER protect_audit BEFORE UPDATE OR DELETE OR TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION reject_audit_change();

-- Only trusted service logins may supply application context. Direct SQL uses login identity.
CREATE FUNCTION audit_change() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER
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
        IF actor_kind IS NULL OR actor_kind = 'OPERATOR' OR actor_identity IS NULL THEN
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

CREATE TRIGGER audit_contributors AFTER INSERT OR UPDATE ON contributors
    FOR EACH ROW EXECUTE FUNCTION audit_change(
        'CONTRIBUTOR', 'status category_id deleted_at', 'username full_name email_lookup_hash primary_phone_lookup_hash secondary_phone_encrypted');
CREATE TRIGGER audit_contributor_profiles AFTER INSERT OR UPDATE ON contributor_profiles
    FOR EACH ROW EXECUTE FUNCTION audit_change(
        'CONTRIBUTOR_PROFILE', 'deleted_at', 'biography profile_picture_key');
CREATE TRIGGER audit_contributor_credentials AFTER INSERT OR UPDATE ON contributor_credentials
    FOR EACH ROW EXECUTE FUNCTION audit_change(
        'CONTRIBUTOR_CREDENTIAL', 'locked_until must_change_password deleted_at', 'password_hash');
CREATE TRIGGER audit_contributor_categories AFTER INSERT OR UPDATE ON contributor_categories
    FOR EACH ROW EXECUTE FUNCTION audit_change(
        'CONTRIBUTOR_CATEGORY', 'code name is_active deleted_at', '');
CREATE TRIGGER audit_contributor_social_links AFTER INSERT OR UPDATE ON contributor_social_links
    FOR EACH ROW EXECUTE FUNCTION audit_change(
        'CONTRIBUTOR_SOCIAL_LINK', 'platform is_active deleted_at', 'url display_name');
