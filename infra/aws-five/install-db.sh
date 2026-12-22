#!/usr/bin/env bash
# For a fresh Ubuntu PostgreSQL 18/main cluster only.
set -euo pipefail
ip -4 addr show | grep -Fq 'inet 10.0.12.20/'
test "$(sudo -u postgres psql -XAtc "SELECT count(*) FROM pg_database WHERE datname NOT IN ('postgres','template0','template1')")" = 0
dir=/etc/postgresql/18/main
test -s "$dir/pg_hba.conf"
test ! -e "$dir/pg_hba.conf.pre-byw"
cp -p "$dir/pg_hba.conf" "$dir/pg_hba.conf.pre-byw"
install -o postgres -g postgres -m 0600 database.key "$dir/byw.key"
install -o postgres -g postgres -m 0644 database.crt "$dir/byw.crt"
cat >"$dir/conf.d/byw.conf" <<'PG'
listen_addresses = '127.0.0.1,10.0.12.20'
ssl = on
ssl_min_protocol_version = 'TLSv1.2'
ssl_cert_file = '/etc/postgresql/18/main/byw.crt'
ssl_key_file = '/etc/postgresql/18/main/byw.key'
password_encryption = 'scram-sha-256'
max_connections = 36
shared_buffers = '128MB'
work_mem = '2MB'
jit = off
PG
cat >"$dir/pg_hba.conf" <<'PG'
local all postgres peer
hostssl contributor_db contributor_runtime 10.0.11.11/32 scram-sha-256
hostssl order_db order_runtime 10.0.11.12/32 scram-sha-256
hostssl payment_db payment_runtime 10.0.12.13/32 scram-sha-256
hostssl contributor_db contributor_migration 127.0.0.1/32 scram-sha-256
hostssl order_db order_migration 127.0.0.1/32 scram-sha-256
hostssl payment_db payment_migration 127.0.0.1/32 scram-sha-256
PG
pg_ctlcluster 18 main restart
sudo -u postgres psql -X -c "SELECT line_number,error FROM pg_hba_file_rules WHERE error IS NOT NULL;"
# Run from a root-only staging directory. Read the six passwords interactively.
for role in CONTRIBUTOR ORDER PAYMENT; do
    for type in DB MIGRATION; do
        name="${role}_${type}_PASSWORD"
        read -r -s -p "$name: " "$name"
        echo
        [[ -n "${!name}" ]]
        export "$name"
    done
done
runuser -u postgres -- psql -X -v ON_ERROR_STOP=1 -d postgres <01-databases.sql
