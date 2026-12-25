#!/usr/bin/env bash
cd "$(dirname "$0")/../../services/order_service"
set -euo pipefail
umask 077
temp=$(mktemp -d)
export PGHOST="$temp" PGPORT="$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')"
export PGUSER="$(id -un)" PGDATABASE=postgres
initdb -A scram-sha-256 --auth-local=trust -D "$temp/db" --pwfile=<(openssl rand -hex 32) >/dev/null
trap 'pg_ctl -D "$temp/db" -m fast stop >/dev/null || exit 1; rm -rf "$temp"' EXIT
pg_ctl -D "$temp/db" -l "$temp/postgres.log" -o "-k $temp -p $PGPORT -h 127.0.0.1" start
for name in ORDER_DB_PASSWORD ORDER_MIGRATION_PASSWORD PAYMENT_DB_PASSWORD PAYMENT_MIGRATION_PASSWORD; do
    export "$name=$(openssl rand -hex 32)"
done
sed -n '/^\\getenv migration_password ORDER/,$p' ../../infra/init/01-databases.sql | psql -Xq -v ON_ERROR_STOP=1
export ORDER_DB_URL="jdbc:postgresql://127.0.0.1:$PGPORT/order_db"
export PAYMENT_DB_URL="jdbc:postgresql://127.0.0.1:$PGPORT/payment_db"
export ORDER_OPERATOR_ID=sandbox-pricing ORDER_AES_VERSION=1 ORDER_AES_KEYS="1:$(openssl rand -base64 32 | tr '+/' '-_')"
for name in ORDER_CURSOR_HMAC_KEY OPERATOR_TO_ORDER_KEY CONTRIBUTOR_TO_ORDER_KEY PAYMENT_TO_ORDER_KEY ORDER_TO_PAYMENT_KEY ORDER_TO_CONTRIBUTOR_KEY CONTRIBUTOR_TO_PAYMENT_KEY INVESTIGATION_TO_ORDER_KEY INVESTIGATION_TO_PAYMENT_KEY; do
    export "$name=$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=')"
done
export PAYMENT_BASE_URL=http://127.0.0.1:8083 CONTRIBUTOR_BASE_URL=http://127.0.0.1:8081 ORDER_LOG_LEVEL=WARN WHATSAPP_ENABLED=false
export FLYWAY_URL="$ORDER_DB_URL" FLYWAY_USER=order_migration FLYWAY_PASSWORD="$ORDER_MIGRATION_PASSWORD"
mvn -o -B flyway:migrate flyway:validate
psql -Xq -v ON_ERROR_STOP=1 -d order_db <<'SQL'
SET app.reason='Test';
INSERT INTO appreciation_items(id,name,icon,price_in_paise,is_active) VALUES(gen_random_uuid(),'Tea','🍵',10000,true);
INSERT INTO commission_configs(id,commission_rate_bps,effective_from,is_active) VALUES(gen_random_uuid(),1000,now()-interval '1 day',true);
INSERT INTO orders(id,contributor_id,appreciation_item_id,item_name_snapshot,item_price_in_paise,
 commission_config_id,commission_rate_bps,commission_amount_in_paise,contributor_entitlement_in_paise,
 estimated_gateway_fee_in_paise,estimated_gateway_tax_in_paise,total_payable_in_paise,expires_at,payment_account_id)
SELECT CASE WHEN n=1 THEN '10000000-0000-4000-8000-000000000001'::uuid ELSE gen_random_uuid() END,
 gen_random_uuid(),i.id,'Tea',10000,c.id,1000,1000,9000,205,37,10242,now()+interval '30 minutes',gen_random_uuid()
FROM appreciation_items i, commission_configs c,generate_series(1,21) n;
SQL
mvn -B -o -Psandbox -Dtest=InvestigationIT test
psql -Xq -v ON_ERROR_STOP=1 -d order_db <<'SQL'
INSERT INTO whatsapp_notification_jobs
(id, order_id, status, attempt_count, last_attempt_at, next_attempt_at, sent_at, provider_message_id)
SELECT '20000000-0000-4000-8000-000000000001',id,'UNKNOWN',1,now(),NULL,NULL,NULL
FROM orders WHERE id='10000000-0000-4000-8000-000000000001';
INSERT INTO whatsapp_notification_jobs
(id, order_id, status, attempt_count, last_attempt_at, next_attempt_at, sent_at, provider_message_id)
SELECT gen_random_uuid(),id,'SENT',1,now(),NULL,now(),'wamid.other'
FROM orders WHERE id<>'10000000-0000-4000-8000-000000000001' LIMIT 1;
SQL
export ORDER_TEST_MIGRATION_PASSWORD="$ORDER_MIGRATION_PASSWORD"
export ORDER_TEST_CLUSTER=disposable-ci ORDER_TEST_JDBC_URL="$ORDER_DB_URL" ORDER_TEST_PASSWORD="$ORDER_DB_PASSWORD"
mvn -B -o -Psandbox -Dtest=WhatsAppWebhookIT,LifecycleIT test
cd ../payment_processing
export FLYWAY_URL="$PAYMENT_DB_URL" FLYWAY_USER=payment_migration FLYWAY_PASSWORD="$PAYMENT_MIGRATION_PASSWORD"
mvn -o -B flyway:migrate flyway:validate
psql -Xq -v ON_ERROR_STOP=1 -d payment_db <<'SQL'
SET app.reason='Investigation fixture';
INSERT INTO payment_orders(id,order_id,contributor_id,payment_account_id,provider,amount_in_paise,
 appreciation_amount_in_paise,commission_amount_in_paise,contributor_entitlement_in_paise,
 estimated_gateway_fee_in_paise,estimated_gateway_tax_in_paise,expires_at,status,provider_order_id)
VALUES(gen_random_uuid(),'10000000-0000-4000-8000-000000000001',gen_random_uuid(),gen_random_uuid(),
 'RAZORPAY',10242,10000,1000,9000,205,37,now()+interval '30 minutes','CREATED','order_fixture');
INSERT INTO payment_event_time_holds(payment_order_id,provider_payment_id,expected_status)
SELECT id,'pay_fixture','CAPTURED' FROM payment_orders;
INSERT INTO webhook_events(id,provider,provider_event_id,event_type,payload,request_id)
VALUES(gen_random_uuid(),'RAZORPAY','fixture','payment.captured','{"providerOrderId":"order_fixture","secret":"PRIVATE_FIXTURE"}','test');
SQL
mvn -B -o -Psandbox -Dtest=InvestigationIT test
