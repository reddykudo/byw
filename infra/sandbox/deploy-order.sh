#!/usr/bin/env bash
# Run from the build Mac. No application or database credentials are stored here.
set +x
set -euo pipefail
cd "$(dirname "$0")/../.."
key="$HOME/Downloads/ayw.pem"
read -r -p 'Database EC2 public IP or DNS (172.31.43.97): ' database
read -r -p 'Contributor EC2 public IP or DNS (172.31.41.143): ' contributor
read -r -p 'Order EC2 public IP or DNS (172.31.47.237): ' order
for host in "$database" "$contributor" "$order"; do
    [[ "$host" =~ ^[A-Za-z0-9][A-Za-z0-9.-]*$ ]] || exit 1
done
options=(-o IdentitiesOnly=yes -o ForwardAgent=no -o ConnectTimeout=10)
app_key=${BYW_APP_KEY:-$key}
order_key=${BYW_ORDER_KEY:-$key}
db_ssh() { ssh -T "${options[@]}" -i "$key" "ubuntu@$database" "$@"; }
app_ssh() { ssh -T "${options[@]}" -i "$app_key" "ubuntu@$contributor" "$@"; }
order_ssh() { ssh -T "${options[@]}" -i "$order_key" "ubuntu@$order" "$@"; }

echo 'Checking all three hosts before making changes...'
db_ssh 'hostname -I | tr " " "\n" | grep -Fxq 172.31.43.97 && sudo -n test -s /etc/byw/database.env'
app_ssh 'hostname -I | tr " " "\n" | grep -Fxq 172.31.41.143 && sudo -n test -s /etc/byw/contributor.env && systemctl is-active byw-contributor'
order_ssh 'hostname -I | tr " " "\n" | grep -Fxq 172.31.47.237 && sudo -n true && timeout 5 bash -c "true >/dev/tcp/172.31.43.97/5432" && timeout 5 bash -c "true >/dev/tcp/172.31.41.143/22"' || {
    echo 'Check the Order host and private security group rules for database TCP 5432 and Contributor TCP 22.' >&2
    exit 1
}
echo 'Building Order on the Mac...'
mvn -B -q -Psandbox -DskipTests -f services/order_service/pom.xml clean package
jar=services/order_service/target/order-service-0.1.0-SNAPSHOT.jar
digest=$(shasum -a 256 "$jar" | awk '{print $1}')
stage=$(order_ssh 'mktemp -d /tmp/byw-order.XXXXXXXX')
[[ "$stage" =~ ^/tmp/byw-order\.[A-Za-z0-9]{8}$ ]] || exit 1
trap 'order_ssh "rm -f $stage/app.jar $stage/install-order.py; rmdir $stage" || true' EXIT
scp "${options[@]}" -i "$order_key" "$jar" "ubuntu@$order:$stage/app.jar"
scp "${options[@]}" -i "$order_key" infra/sandbox/install-order.py "ubuntu@$order:$stage/install-order.py"

echo 'Preparing the Order host...'
order_ssh 'sudo -n bash -s' <<'PREPARE'
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
if ! swapon --show=NAME --noheadings | grep -q . && [[ ! -e /swapfile ]]; then
    test "$(df -Pk / | awk 'NR==2 {print $4}')" -gt 2621440
    (umask 077; fallocate -l 1G /swapfile)
    mkswap /swapfile
    swapon /swapfile
    grep -q '^/swapfile[[:space:]]' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
if ! dpkg-query -W -f='${Status}\n' openjdk-21-jre-headless postgresql-client-18 2>/dev/null | grep -c 'install ok installed' | grep -qx 2; then
    apt-get update
    apt-get install -y --no-install-recommends openjdk-21-jre-headless postgresql-client-18 openssh-client openssl
fi
test -x /usr/lib/jvm/java-21-openjdk-amd64/bin/java
install -d -m 700 /etc/byw
install -d -m 755 /opt/byw /opt/byw/order
for user in byw-order byw-link; do
    if ! id "$user" >/dev/null 2>&1; then
        useradd --system --user-group --no-create-home --shell /usr/sbin/nologin "$user"
    fi
done
install -d -m 700 -o byw-link -g byw-link /var/lib/byw-link
if [[ ! -f /var/lib/byw-link/id_ed25519 ]]; then
    runuser -u byw-link -- ssh-keygen -q -t ed25519 -N '' -f /var/lib/byw-link/id_ed25519
fi
PREPARE

public_key=$(order_ssh 'sudo -n cut -d" " -f2 /var/lib/byw-link/id_ed25519.pub')
[[ "$public_key" =~ ^[A-Za-z0-9+/]{68}$ ]] || exit 1
app_ssh "sudo -n bash -s -- $public_key" <<'LINK'
set -euo pipefail
home=/var/lib/byw-order-link
if ! id byw-order-link >/dev/null 2>&1; then
    useradd --system --user-group --home-dir "$home" --no-create-home --shell /usr/sbin/nologin byw-order-link
fi
test "$(getent passwd byw-order-link | cut -d: -f6)" = "$home"
policy=$(/usr/sbin/sshd -T -C user=byw-order-link,addr=172.31.47.237,host=172.31.47.237)
grep -qx 'gatewayports no' <<< "$policy" || { echo 'Expected GatewayPorts no on Contributor.' >&2; exit 1; }
grep -Eq '^allowtcpforwarding (yes|all)$' <<< "$policy" || { echo 'SSH forwarding disabled for link user.' >&2; exit 1; }
install -d -m 755 "$home" "$home/.ssh"
file="$home/.ssh/authorized_keys"
rule='from="172.31.47.237",restrict,port-forwarding,permitopen="127.0.0.1:8081",permitlisten="127.0.0.1:8082",command="/usr/bin/false" ssh-ed25519 '
if [[ -s "$file" ]]; then
    test "$(cat "$file")" = "$rule$1" || { echo 'Existing link key differs. Review it before replacing.' >&2; exit 1; }
else
    printf '%s%s\n' "$rule" "$1" > "$file"
    chmod 644 "$file"
fi
LINK

db_ssh 'sudo -n bash -s' <<'DATABASE'
set -euo pipefail
cd /
sql() { runuser -u postgres -- psql -XAt -v ON_ERROR_STOP=1 -d order_db -c "$1"; }
test "$(sql 'SHOW ssl')" = on
test "$(sql 'SELECT count(*) FROM flyway_schema_history WHERE success AND version IS NOT NULL')" -ge 5
file=$(sql 'SHOW hba_file')
rule='hostssl order_db order_runtime 172.31.47.237/32 scram-sha-256'
if ! grep -Fxq "$rule" "$file"; then
    backup="$file.byw-$(date +%Y%m%d%H%M%S)"
    cp -p "$file" "$backup"
    printf '\n%s\n' "$rule" >> "$file"
    if ! test "$(sql 'SELECT count(*) FROM pg_hba_file_rules WHERE error IS NOT NULL')" = 0; then
        cp -p "$backup" "$file"
        exit 1
    fi
fi
test "$(sql 'SELECT pg_reload_conf()')" = t
DATABASE

# Pipe only scoped credentials and public certificates between authenticated SSH connections.
transfer() {
    app_ssh 'sudo -n grep -E "^(CONTRIBUTOR_TO_ORDER_KEY|ORDER_TO_CONTRIBUTOR_KEY)=" /etc/byw/contributor.env && sudo -n cut -d" " -f1,2 /etc/ssh/ssh_host_ed25519_key.pub' || return 1
    db_ssh 'sudo -n bash -s' <<'CREDENTIALS'
set -euo pipefail
cd /
grep '^ORDER_DB_PASSWORD=' /etc/byw/database.env
cert=$(runuser -u postgres -- psql -XAt -v ON_ERROR_STOP=1 -c 'SHOW ssl_cert_file')
if [[ "$cert" != /* ]]; then
    data=$(runuser -u postgres -- psql -XAt -v ON_ERROR_STOP=1 -c 'SHOW data_directory')
    cert="$data/$cert"
fi
openssl x509 -in "$cert" -outform PEM
CREDENTIALS
}
transfer | order_ssh "cd $stage && sudo -n python3 install-order.py $digest"
echo 'Testing the reverse route from Contributor...'
app_ssh 'curl -fsS --max-time 8 http://127.0.0.1:8082/api/v1/appreciation-items && echo'
order_ssh 'free -h; systemctl is-active byw-order-link byw-order'
