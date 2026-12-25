#!/usr/bin/env bash
# Local sandbox only. The two SSM tunnels must already be running.
set -euo pipefail
umask 077
cd "$(dirname "$0")"
base="$HOME/arsr-infra"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
(cd "$work" && jar xf "$base/deploy/contributor/contributor.jar" BOOT-INF/classes BOOT-INF/lib)
classpath="$work:$work/BOOT-INF/classes:$work/BOOT-INF/lib/*"

# Adapt only a temporary copy. Preserve the original single-tunnel SSH workflow.
python3 - "$work" <<'PY'
from pathlib import Path
import sys
source = Path('SandboxContributor.java').read_text()
for call, variable in [('DriverManagerDataSource(url,', 'RUNTIME_JDBC_URL'),
                       ('DriverManager.getConnection(url,', 'MIGRATION_JDBC_URL')]:
    if source.count(call) != 1:
        raise SystemExit('Unexpected sandbox seeder version')
    source = source.replace(call, call.replace('url,', 'System.getenv("' + variable + '"),'))
(Path(sys.argv[1]) / 'SandboxContributor.java').write_text(source)
PY
javac -proc:none -cp "$classpath" -d "$work" "$work/SandboxContributor.java"
echo "Seeder compiled."
if [[ ${1:-} == --compile-only ]]; then exit 0; fi

source "$base/secrets/database.env"
source "$base/secrets/contributor-privacy.env"
source "$base/secrets/dummy-user.env"
export PGSSLROOTCERT="$base/certificates/ca.crt" PGSSLMODE=verify-full PGCONNECT_TIMEOUT=8
check_connection() {
    local result
    result=$(PGPASSWORD="$3" psql -XAtw -h 127.0.0.1 -p "$1" -U "$2" -d contributor_db \
        -c 'SELECT inet_client_addr() FROM pg_stat_ssl WHERE pid=pg_backend_pid() AND ssl')
    [[ "$result" == "$4" ]] || { echo "Unexpected source for $2"; exit 1; }
    echo "$2 TLS verified from $result"
}
check_connection 15432 contributor_migration "$CONTRIBUTOR_MIGRATION_PASSWORD" 127.0.0.1
check_connection 15433 contributor_runtime "$CONTRIBUTOR_DB_PASSWORD" 10.0.11.11
read -r -p 'Type APPROVE to create and verify the sandbox dummy account: ' SANDBOX_REVIEW
[[ "$SANDBOX_REVIEW" == APPROVE ]] || { echo 'Cancelled'; exit 1; }

options="contributor_db?sslmode=verify-full&sslrootcert=$PGSSLROOTCERT&connectTimeout=8&socketTimeout=30"
export MIGRATION_JDBC_URL="jdbc:postgresql://127.0.0.1:15432/$options"
export RUNTIME_JDBC_URL="jdbc:postgresql://127.0.0.1:15433/$options"
export BYW_SEED_MODE=SANDBOX SANDBOX_REVIEW SANDBOX_OPERATOR="sandbox-$(id -un)"
export CONTRIBUTOR_MIGRATION_PASSWORD CONTRIBUTOR_DB_PASSWORD DUMMY_PASSWORD
export CONTRIBUTOR_AES_KEYS CONTRIBUTOR_AES_VERSION CONTRIBUTOR_EMAIL_HMAC_KEY CONTRIBUTOR_PHONE_HMAC_KEY
java -cp "$classpath" in.byw.contributor.privacy.SandboxContributor
