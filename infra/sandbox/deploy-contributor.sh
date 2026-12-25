#!/usr/bin/env bash
# Run on the build Mac. The two Ubuntu sandbox hosts must allow SSH and passwordless sudo.
set +x
set -euo pipefail
cd "$(dirname "$0")/../.."
key="$HOME/Downloads/ayw.pem"
read -r -p 'Database EC2 public IP or DNS: ' database
read -r -p 'Application EC2 public IP or DNS: ' application
for host in "$database" "$application"; do
    [[ "$host" =~ ^[A-Za-z0-9][A-Za-z0-9.-]*$ ]] || exit 1
done
options=(-o IdentitiesOnly=yes -o ConnectTimeout=10 -o ForwardAgent=no)
db_ssh() { ssh "${options[@]}" -i "$key" "ubuntu@$database" "$@"; }
app_key=${BYW_APP_KEY:-$key}
app_ssh() { ssh "${options[@]}" -i "$app_key" "ubuntu@$application" "$@"; }
echo 'Checking server identities and access...'
db_ssh 'hostname -I | tr " " "\n" | grep -Fxq 172.31.43.97 && sudo -n test -s /etc/byw/contributor-privacy.env'
app_ssh 'hostname -I | tr " " "\n" | grep -Fxq 172.31.41.143 && sudo -n true && command -v java psql python3 openssl'
echo 'Building the sandbox JAR locally...'
mvn -B -q -Psandbox -DskipTests -f services/contributor_service/pom.xml clean package
jar=services/contributor_service/target/contributor-service-0.1.0-SNAPSHOT.jar
digest=$(shasum -a 256 "$jar" | awk '{print $1}')
stage=$(app_ssh 'mktemp -d /tmp/byw-deploy.XXXXXXXX')
[[ "$stage" =~ ^/tmp/byw-deploy\.[A-Za-z0-9]{8}$ ]] || exit 1
trap 'app_ssh "rm -f $stage/app.jar $stage/install.py $stage/login.py; rmdir $stage" || true' EXIT
copy() { scp "${options[@]}" -i "$app_key" "$1" "ubuntu@$application:$stage/$2"; }
copy "$jar" app.jar
copy infra/sandbox/install-contributor.py install.py
copy infra/sandbox/check-login.py login.py
# The payload travels directly between SSH processes. No local credential file.
db_ssh 'sudo -n bash -s' <<'REMOTE' | app_ssh "cd $stage && sudo -n python3 install.py $digest"
set -euo pipefail
cd /
cert=$(runuser -u postgres -- psql -XAt -v ON_ERROR_STOP=1 -c 'SHOW ssl_cert_file')
if [[ "$cert" != /* ]]; then
    data=$(runuser -u postgres -- psql -XAt -v ON_ERROR_STOP=1 -c 'SHOW data_directory')
    cert="$data/$cert"
fi
grep '^CONTRIBUTOR_DB_PASSWORD=' /etc/byw/database.env
grep -E '^CONTRIBUTOR_(AES_VERSION|AES_KEYS|EMAIL_HMAC_KEY|PHONE_HMAC_KEY)=' /etc/byw/contributor-privacy.env
openssl x509 -in "$cert" -outform PEM
REMOTE
echo 'Contributor deployed. Optional one-time dummy login check follows.'
app_ssh -t "python3 $stage/login.py"
