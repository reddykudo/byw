#!/usr/bin/env bash
# Run from services/order_service with local PostgreSQL 18 binaries.
set -euo pipefail
umask 077
temp=$(mktemp -d)
export PGHOST="$temp" PGPORT="$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')"
export PGUSER="$(id -un)" PGDATABASE=postgres
initdb -A scram-sha-256 --auth-local=trust -D "$temp/db" --pwfile=<(openssl rand -hex 32) >/dev/null
trap 'pg_ctl -D "$temp/db" -m fast stop >/dev/null || exit 1; rm -rf "$temp"' EXIT
pg_ctl -D "$temp/db" -l "$temp/postgres.log" -o "-k $temp -p $PGPORT -h 127.0.0.1" start
export ORDER_DB_PASSWORD=$(openssl rand -hex 32) ORDER_MIGRATION_PASSWORD=$(openssl rand -hex 32)
sed -n '/^\\getenv migration_password ORDER/,/^ALTER DATABASE order_db/p' ../../infra/init/01-databases.sql | psql -Xq -v ON_ERROR_STOP=1
export ORDER_DB_URL="jdbc:postgresql://127.0.0.1:$PGPORT/order_db"
export FLYWAY_URL="$ORDER_DB_URL" FLYWAY_USER=order_migration FLYWAY_PASSWORD="$ORDER_MIGRATION_PASSWORD"
mvn -o -B flyway:migrate flyway:validate
export ORDER_OPERATOR_ID=sandbox-pricing ORDER_AES_VERSION=1 ORDER_AES_KEYS="1:$(openssl rand -base64 32 | tr '+/' '-_')"
for name in ORDER_CURSOR_HMAC_KEY OPERATOR_TO_ORDER_KEY CONTRIBUTOR_TO_ORDER_KEY PAYMENT_TO_ORDER_KEY ORDER_TO_PAYMENT_KEY ORDER_TO_CONTRIBUTOR_KEY; do
    export "$name=$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=')"
done
export PAYMENT_BASE_URL=http://127.0.0.1:8083 CONTRIBUTOR_BASE_URL=http://127.0.0.1:8081 ORDER_LOG_LEVEL=WARN WHATSAPP_ENABLED=false
mvn -B -o -Psandbox -Dtest=PricingIT test
test "$(psql -XAt -d order_db -c "SELECT count(*) FROM audit_logs WHERE actor_type='OPERATOR' AND actor_id='sandbox-pricing' AND request_id IS NOT NULL AND reason='Review'")" = 5
echo 'Verified 5 pricing audit rows'
