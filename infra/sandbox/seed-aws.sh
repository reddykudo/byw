#!/usr/bin/env bash
# Run on the Mac with the AWS sandbox PostgreSQL tunnel already listening on 15432.
set +x
set -euo pipefail
umask 077
cd "$(dirname "$0")/../.."
repo=$PWD
fail() { printf '%s\n' "$1" >&2; exit 1; }
for tool in ssh psql mvn jar java javac; do
    command -v "$tool" >/dev/null || fail "Missing local tool: $tool"
done
key="$HOME/Downloads/ayw.pem"
[[ -r "$key" ]] || fail "Missing $key"
read -r -p 'AWS sandbox public IP or DNS name (without ubuntu@): ' host
[[ "$host" =~ ^[A-Za-z0-9][A-Za-z0-9.-]*$ ]] || fail 'Invalid host.'
echo "Target: ubuntu@$host, tunnel port 15432. Tea ₹100, Dosa ₹200, sandbox commission 10%."
read -r -p 'Type SANDBOX to initialize this test environment: ' BYW_SEED_MODE
[[ "$BYW_SEED_MODE" == SANDBOX ]] || fail 'Cancelled.'
read -r -s -p 'Choose dummyuser login password (14-128 characters, same password on reruns): ' DUMMY_PASSWORD
echo
read -r -s -p 'Repeat password: ' confirmation
echo
[[ "$DUMMY_PASSWORD" == "$confirmation" && ${#DUMMY_PASSWORD} -ge 14 && ${#DUMMY_PASSWORD} -le 128 ]] || fail 'Password mismatch or invalid length.'
unset confirmation
read -r -p 'Type APPROVE to simulate operator verification of the dummy bank account, or Enter to leave pending: ' SANDBOX_REVIEW
[[ -z "$SANDBOX_REVIEW" || "$SANDBOX_REVIEW" == APPROVE ]] || fail 'Invalid review option.'
SANDBOX_OPERATOR="sandbox-$(id -un)"
work=$(mktemp -d)
trap 'rm -f "$work/seed.log"; rm -rf "$work/BOOT-INF" "$work/in"; rmdir "$work" || true' EXIT
echo 'Building the Contributor encryption and login code on your Mac...'
mvn -B -q -Psandbox -DskipTests -f services/contributor_service/pom.xml package
(
    cd "$work"
    jar xf "$repo/services/contributor_service/target/contributor-service-0.1.0-SNAPSHOT.jar" BOOT-INF/classes BOOT-INF/lib
    javac -proc:none -cp 'BOOT-INF/classes:BOOT-INF/lib/*' -d . "$repo/infra/sandbox/SandboxContributor.java"
)

# Read only the required values over SSH. Never evaluate remote output as shell commands.
settings=$(ssh -T -o IdentitiesOnly=yes -i "$key" "ubuntu@$host" 'sudo -n bash -s' <<'REMOTE'
set -euo pipefail
umask 077
cd /etc/byw
test -s database.env
exec 9>seed.lock
flock -n 9
file=contributor-privacy.env
if [[ ! -e "$file" ]]; then
    count=$(runuser -u postgres -- psql -XAt -v ON_ERROR_STOP=1 -d contributor_db -c 'SELECT count(*) FROM contributors')
    [[ "$count" == 0 ]] || { echo 'Existing contributors detected. Restore original privacy keys.' >&2; exit 1; }
    if grep -qsE '^CONTRIBUTOR_(AES_KEYS|EMAIL_HMAC_KEY|PHONE_HMAC_KEY)=' ./*.env; then
        echo 'Existing privacy configuration found. Do not create replacement keys.' >&2
        exit 1
    fi
    random_key() { openssl rand -base64 32 | tr '/+' '_-' | tr -d '=\n'; }
    tmp=$(mktemp /etc/byw/.privacy.XXXXXX)
    trap 'rm -f "$tmp"' EXIT
    {
        echo 'CONTRIBUTOR_AES_VERSION=1'
        printf 'CONTRIBUTOR_AES_KEYS=1:'; random_key; echo
        printf 'CONTRIBUTOR_EMAIL_HMAC_KEY='; random_key; echo
        printf 'CONTRIBUTOR_PHONE_HMAC_KEY='; random_key; echo
    } >"$tmp"
    mv "$tmp" "$file"
fi
test -s "$file"
grep -E '^(CONTRIBUTOR_MIGRATION_PASSWORD|CONTRIBUTOR_DB_PASSWORD|ORDER_MIGRATION_PASSWORD)=' database.env
grep -E '^CONTRIBUTOR_(AES_KEYS|AES_VERSION|EMAIL_HMAC_KEY|PHONE_HMAC_KEY)=' "$file"
REMOTE
) || fail 'SSH configuration failed. Check the host, key, and sudo permissions.'
unset ORDER_MIGRATION_PASSWORD CONTRIBUTOR_MIGRATION_PASSWORD CONTRIBUTOR_DB_PASSWORD CONTRIBUTOR_AES_KEYS CONTRIBUTOR_AES_VERSION CONTRIBUTOR_EMAIL_HMAC_KEY CONTRIBUTOR_PHONE_HMAC_KEY
while IFS='=' read -r name value; do
    case "$name" in
        ORDER_MIGRATION_PASSWORD|CONTRIBUTOR_MIGRATION_PASSWORD|CONTRIBUTOR_DB_PASSWORD|CONTRIBUTOR_AES_KEYS|CONTRIBUTOR_AES_VERSION|CONTRIBUTOR_EMAIL_HMAC_KEY|CONTRIBUTOR_PHONE_HMAC_KEY)
            [[ -n "$value" ]] || fail 'Missing credential.'
            printf -v "$name" '%s' "$value" ;;
        *) fail 'Unexpected SSH output. No values displayed.' ;;
    esac
done <<< "$settings"
unset settings value
: "${CONTRIBUTOR_AES_VERSION:?}" "${CONTRIBUTOR_AES_KEYS:?}" "${CONTRIBUTOR_EMAIL_HMAC_KEY:?}" "${CONTRIBUTOR_PHONE_HMAC_KEY:?}"
: "${CONTRIBUTOR_MIGRATION_PASSWORD:?}" "${CONTRIBUTOR_DB_PASSWORD:?}" "${ORDER_MIGRATION_PASSWORD:?}"
export PGCONNECT_TIMEOUT=5
order_sql() {
    PGPASSWORD="$ORDER_MIGRATION_PASSWORD" psql -X -w -h 127.0.0.1 -p 15432 -U order_migration -d order_db -v ON_ERROR_STOP=1 "$@"
}
catalogue=$(order_sql -Atc "
SELECT CASE
 WHEN NOT EXISTS (SELECT FROM appreciation_items) AND NOT EXISTS (SELECT FROM commission_configs) THEN 'empty'
 WHEN (SELECT count(*) FROM appreciation_items)=2
 AND (SELECT count(*) FROM appreciation_items WHERE is_active AND deleted_at IS NULL AND
    ((name='Tea' AND price_in_paise=10000) OR (name='Dosa' AND price_in_paise=20000)))=2
 AND (SELECT count(*) FROM commission_configs WHERE is_active AND commission_rate_bps=1000)=1
 THEN 'ready' ELSE 'conflict' END")
case "$catalogue" in
    empty) order_sql -v tea_price=10000 -v dosa_price=20000 -v commission_bps=1000 \
        -v reason='Initial sandbox catalogue' -f infra/sandbox/catalogue.sql ;;
    ready) echo 'Matching catalogue already present.' ;;
    *) fail 'Existing catalogue differs. Nothing overwritten.' ;;
esac
order_sql -c 'SELECT name, price_in_paise/100 AS rupees FROM appreciation_items WHERE is_active ORDER BY price_in_paise' \
          -c 'SELECT commission_rate_bps/100.0 AS commission_percent FROM commission_configs WHERE is_active'
unset ORDER_MIGRATION_PASSWORD
export CONTRIBUTOR_MIGRATION_PASSWORD CONTRIBUTOR_DB_PASSWORD CONTRIBUTOR_AES_KEYS CONTRIBUTOR_AES_VERSION
export CONTRIBUTOR_EMAIL_HMAC_KEY CONTRIBUTOR_PHONE_HMAC_KEY DUMMY_PASSWORD BYW_SEED_MODE SANDBOX_OPERATOR SANDBOX_REVIEW
java -cp "$work:$work/BOOT-INF/classes:$work/BOOT-INF/lib/*" in.byw.contributor.privacy.SandboxContributor
echo 'Sandbox seed complete. Login email: dummyuser@example.test'
echo 'Keep /etc/byw/contributor-privacy.env on AWS and load it when deploying Contributor.'
