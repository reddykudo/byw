#!/usr/bin/env bash
# Run from services/contributor_service with local PostgreSQL 18 binaries.
set -euo pipefail
umask 077
temp=$(mktemp -d)
export PGHOST="$temp" PGPORT="$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')"
export PGUSER="$(id -un)" PGDATABASE=postgres
initdb -A scram-sha-256 --auth-local=trust -D "$temp/db" --pwfile=<(openssl rand -hex 32) >/dev/null
trap 'pg_ctl -D "$temp/db" -m fast stop >/dev/null || exit 1; rm -rf "$temp"' EXIT
pg_ctl -D "$temp/db" -l "$temp/postgres.log" -o "-k $temp -p $PGPORT -h 127.0.0.1" start
export CONTRIBUTOR_DB_PASSWORD=$(openssl rand -hex 32) CONTRIBUTOR_MIGRATION_PASSWORD=$(openssl rand -hex 32)
sed '/^\\getenv migration_password ORDER/,$d' ../../infra/init/01-databases.sql | psql -Xq
export CONTRIBUTOR_DB_URL="jdbc:postgresql://127.0.0.1:$PGPORT/contributor_db"
export FLYWAY_URL="$CONTRIBUTOR_DB_URL" FLYWAY_USER=contributor_migration FLYWAY_PASSWORD="$CONTRIBUTOR_MIGRATION_PASSWORD"
mvn -o -B flyway:migrate flyway:validate
export OPERATOR_TEST_IMAGES="$temp/images" CONTRIBUTOR_MANAGER_ID=sandbox-test CONTRIBUTOR_OPERATOR_ID=sandbox-bank
export CONTRIBUTOR_AES_VERSION=1 CONTRIBUTOR_AES_KEYS="1:$(openssl rand -base64 32 | tr '+/' '-_')"
for name in CONTRIBUTOR_EMAIL_HMAC_KEY CONTRIBUTOR_PHONE_HMAC_KEY OPERATOR_TO_CONTRIBUTOR_KEY MANAGER_TO_CONTRIBUTOR_KEY ORDER_TO_CONTRIBUTOR_KEY CONTRIBUTOR_TO_ORDER_KEY CONTRIBUTOR_TO_PAYMENT_KEY; do
    export "$name=$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=')"
done
if [[ "$(uname -sm)" == "Darwin arm64" ]]; then export SPRING_PROFILES_INCLUDE=operator-image-fixture; fi
export PAYMENT_BASE_URL=http://127.0.0.1:8083 ORDER_BASE_URL=http://127.0.0.1:8082 CONTRIBUTOR_LOG_LEVEL=WARN
mvn -B -o -Psandbox -Dtest=OperatorManagementIT,ContributorSandboxIT test
test "$(psql -XAt -d contributor_db -c "SELECT count(*) FROM audit_logs WHERE actor_id='sandbox-test' AND actor_type='OPERATOR' AND reason LIKE 'gcm:%' AND request_id IS NOT NULL")" = 8
echo 'Verified 8 operator audit entries'
test "$(psql -XAt -d contributor_db -c "SELECT count(*) FROM audit_logs WHERE actor_id='sandbox-bank' AND actor_type='OPERATOR' AND reason LIKE 'gcm:%' AND request_id IS NOT NULL")" = 8
echo 'Verified 8 bank review audit entries'
