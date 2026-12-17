CREATE TABLE audit_logs (
    id uuid DEFAULT gen_random_uuid() CONSTRAINT pk_audit_logs PRIMARY KEY,
    entity_type varchar(50) NOT NULL CHECK (entity_type IN ('PAYMENT_ORDER', 'PAYMENT_ATTEMPT', 'WEBHOOK_EVENT')),
    entity_id uuid NOT NULL,
    action varchar(50) NOT NULL CHECK (action IN ('INSERT', 'UPDATE', 'DELETE')),
    actor_type varchar(20) NOT NULL CHECK (actor_type IN ('OPERATOR')),
    actor_id varchar(100) NOT NULL CHECK (btrim(actor_id) <> ''),
    old_values jsonb CHECK (jsonb_typeof(old_values) = 'object'),
    new_values jsonb CHECK (jsonb_typeof(new_values) = 'object'),
    reason varchar(500) NOT NULL CHECK (btrim(reason) <> ''),
    request_id varchar(100),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_audit_entity ON audit_logs (entity_type, entity_id, created_at DESC, id DESC);
CREATE INDEX idx_audit_actor ON audit_logs (actor_id, created_at DESC, id DESC);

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
    IF session_user = 'payment_runtime' THEN
        RETURN NULL;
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

CREATE TRIGGER audit_payment_orders AFTER INSERT OR UPDATE ON payment_orders
    FOR EACH ROW EXECUTE FUNCTION audit_change(
        'PAYMENT_ORDER', 'status provider_order_id', '');
CREATE TRIGGER audit_payment_attempts AFTER INSERT OR UPDATE ON payment_attempts
    FOR EACH ROW EXECUTE FUNCTION audit_change(
        'PAYMENT_ATTEMPT', 'status is_accepted authorized_at captured_at verified_at', '');
CREATE TRIGGER audit_webhook_events AFTER INSERT OR UPDATE ON webhook_events
    FOR EACH ROW EXECUTE FUNCTION audit_change(
        'WEBHOOK_EVENT', 'status attempt_count last_error_code', '');
