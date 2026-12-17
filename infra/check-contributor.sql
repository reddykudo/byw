BEGIN;
DO $$
BEGIN
    IF (SELECT count(*) FROM contributor_categories) <> 16
       OR to_regclass('public.contributor_payment_accounts') IS NULL THEN
        RAISE EXCEPTION 'Unexpected contributor baseline';
    END IF;
    IF has_table_privilege(current_user, 'contributor_payment_accounts', 'DELETE')
       OR has_column_privilege(current_user, 'contributor_payment_accounts', 'account_number_encrypted', 'SELECT')
       OR has_column_privilege(current_user, 'contributor_payment_accounts', 'account_holder_name_encrypted', 'UPDATE') THEN
        RAISE EXCEPTION 'Excessive bank account privileges';
    END IF;
    BEGIN
        UPDATE contributor_categories SET is_active = false;
        RAISE EXCEPTION 'Runtime can change categories';
    EXCEPTION WHEN insufficient_privilege THEN NULL;
    END;
END;
$$;
ROLLBACK;
