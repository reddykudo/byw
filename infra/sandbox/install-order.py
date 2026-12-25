"""Order sandbox installer. Run through deploy-order.sh on the Mac."""
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import tempfile
import time
import uuid

BASE = Path("/opt/byw/order")
ENV = Path("/etc/byw/order.env")
CERT = BASE / "postgres.crt"
JAR = BASE / "app.jar"
HOSTS = BASE / "known_hosts"
UNIT = Path("/etc/systemd/system/byw-order.service")
LINK = UNIT.with_name("byw-order-link.service")
DB = "172.31.43.97"
APP = "172.31.41.143"
SCOPED = {"CONTRIBUTOR_TO_ORDER_KEY", "ORDER_TO_CONTRIBUTOR_KEY", "ORDER_DB_PASSWORD"}

LINK_UNIT = f"""[Unit]
Description=BYW private Contributor and Order loopback forwards
After=network-online.target
Wants=network-online.target
StartLimitIntervalSec=0

[Service]
User=byw-link
ExecStart=/usr/bin/ssh -F /dev/null -NT -i /var/lib/byw-link/id_ed25519 -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes -o UserKnownHostsFile={HOSTS} -o ExitOnForwardFailure=yes -o ServerAliveInterval=15 -o ServerAliveCountMax=3 -o ConnectTimeout=8 -L 127.0.0.1:8081:127.0.0.1:8081 -R 127.0.0.1:8082:127.0.0.1:8082 byw-order-link@{APP}
Restart=always
RestartSec=10
NoNewPrivileges=true
ProtectSystem=strict
ProtectHome=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
"""

ORDER_UNIT = f"""[Unit]
Description=BYW Order sandbox
After=network-online.target byw-order-link.service
Wants=network-online.target byw-order-link.service
StartLimitIntervalSec=180
StartLimitBurst=3

[Service]
User=byw-order
WorkingDirectory={BASE}
EnvironmentFile={ENV}
ExecStart=/usr/lib/jvm/java-21-openjdk-amd64/bin/java -Xms48m -Xmx160m -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:+ExitOnOutOfMemoryError -jar {JAR}
Restart=on-failure
RestartSec=8
ProtectSystem=strict
ProtectHome=true
NoNewPrivileges=true
PrivateTmp=true
UMask=0077

[Install]
WantedBy=multi-user.target
"""


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def run(*args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def parse_input(text):
    config = {}
    keys, marker, pem = text.partition("-----BEGIN CERTIFICATE-----")
    host_key = None
    for line in keys.splitlines():
        if re.fullmatch(r"ssh-ed25519 [A-Za-z0-9+/]{68}", line):
            require(host_key is None, "Repeated SSH host key")
            host_key = line
        else:
            name, _, value = line.partition("=")
            require(name in SCOPED and name not in config and re.fullmatch(r"[A-Za-z0-9_-]{43,128}", value),
                    "Invalid credential input")
            config[name] = value
    require(set(config) == SCOPED and host_key and marker and len(set(config.values())) == 3,
            "Missing or conflicting credentials")
    require(pem.strip().endswith("-----END CERTIFICATE-----"), "Incomplete PostgreSQL certificate")
    return config, (marker + pem).encode(), f"{APP} {host_key}\n".encode()


def database_check(config, cert):
    with tempfile.NamedTemporaryFile(dir=ENV.parent) as file:
        file.write(cert)
        file.flush()
        run("openssl", "verify", "-check_ss_sig", "-CAfile", file.name, file.name)
        result = run("psql", "-XAtw", "-h", DB, "-U", "order_runtime", "-d", "order_db",
                     "-c", """SELECT EXISTS(SELECT FROM orders) FROM pg_stat_ssl
                              WHERE pid=pg_backend_pid() AND ssl AND EXISTS
                              (SELECT FROM appreciation_items WHERE is_active AND deleted_at IS NULL)""",
                     env=dict(os.environ, PGPASSWORD=config["ORDER_DB_PASSWORD"], PGSSLMODE="verify-ca",
                              PGSSLROOTCERT=file.name, PGCONNECT_TIMEOUT="5"), text=True, stdout=subprocess.PIPE)
    require(result.stdout.strip() in ("t", "f"), "Expected TLS and a seeded catalogue")
    return result.stdout.strip() == "t"


def configure(config, has_orders):
    if ENV.exists():
        previous = dict(line.split("=", 1) for line in ENV.read_text().splitlines())
        require(all(previous.get(k) == config[k] for k in SCOPED), "Review changed credentials before redeploy")
        for key in ("ORDER_AES_KEYS", "ORDER_AES_VERSION", "ORDER_CURSOR_HMAC_KEY",
                    "ORDER_TO_PAYMENT_KEY", "PAYMENT_TO_ORDER_KEY", "PAYMENT_BASE_URL"):
            config[key] = previous[key]
    else:
        require(not has_orders, "Existing orders detected. Restore the original order.env first.")
        config.update(ORDER_AES_VERSION="1", ORDER_AES_KEYS="1:" + secrets.token_urlsafe(32),
                      ORDER_CURSOR_HMAC_KEY=secrets.token_urlsafe(32), ORDER_TO_PAYMENT_KEY=secrets.token_urlsafe(32),
                      PAYMENT_TO_ORDER_KEY=secrets.token_urlsafe(32), PAYMENT_BASE_URL="http://127.0.0.1:8083")
    config.update(SPRING_PROFILES_ACTIVE="sandbox,razorpay-test", ORDER_LOG_LEVEL="INFO",
                  CONTRIBUTOR_BASE_URL="http://127.0.0.1:8081",
                  SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE="4", SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE="1",
                  SERVER_TOMCAT_THREADS_MAX="12", SERVER_TOMCAT_THREADS_MIN_SPARE="2",
                  ORDER_DB_URL=f"jdbc:postgresql://{DB}:5432/order_db?sslmode=verify-ca&sslrootcert={CERT}")
    return "".join(f"{key}={value}\n" for key, value in config.items()).encode()


def write(path, data):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as file:
        file.write(data)
        os.fchmod(file.fileno(), 0o600 if path == ENV else 0o644)
    os.replace(file.name, path)


def get(port, path, key=None):
    headers = {"X-Request-ID": str(uuid.uuid4())}
    if key:
        headers["X-Internal-API-Key"] = key
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=6)
    try:
        connection.request("GET", path, headers=headers)
        response = connection.getresponse()
        require(response.status == 200, f"HTTP {response.status} on port {port}")
        return json.loads(response.read())
    finally:
        connection.close()


def wait_for(port, path, key=None):
    for _ in range(45):
        try:
            return get(port, path, key)
        except (OSError, http.client.HTTPException, RuntimeError):
            time.sleep(2)
    raise RuntimeError(f"Startup check timed out on {port}")


def verify(config):
    contributor = wait_for(8081, "/internal/v1/contributors/eligibility?username=dummyuser",
                           config["ORDER_TO_CONTRIBUTOR_KEY"])["data"]
    contributor_id = uuid.UUID(contributor["contributorId"])
    require(contributor["username"] == "dummyuser", "Unexpected contributor")
    print("Contributor reached, payment eligibility:", contributor["eligible"], flush=True)
    require(wait_for(9082, "/actuator/health")["status"] == "UP", "Order unhealthy")
    catalogue = get(8082, "/api/v1/appreciation-items")["data"]
    require(catalogue["currency"] == "INR" and catalogue["items"], "Catalogue missing")
    history = get(8082, f"/internal/v1/contributors/{contributor_id}/transactions",
                  config["CONTRIBUTOR_TO_ORDER_KEY"])
    require(history["code"] == "TRANSACTIONS_FETCHED", "History check failed")
    print("Order health, catalogue and private history passed.")


def deploy():
    os.umask(0o077)
    jar = Path("app.jar").read_bytes()
    require(hashlib.sha256(jar).hexdigest() == sys.argv[1], "Order JAR checksum mismatch")
    config, cert, hosts = parse_input(sys.stdin.read())
    has_orders = database_check(config, cert)
    files = {ENV: configure(config, has_orders), CERT: cert, HOSTS: hosts, UNIT: ORDER_UNIT.encode(),
             LINK: LINK_UNIT.encode(), JAR: jar}
    previous = {path: path.read_bytes() if path.exists() else None for path in files}
    require(all(previous.values()) or not any(path.exists() for path in files), "Partial previous installation")
    if previous[HOSTS]:
        require(previous[HOSTS] == hosts, "Contributor SSH host key changed")
    try:
        for path, data in files.items():
            write(path, data)
        run("systemctl", "daemon-reload")
        run("systemctl", "restart", "byw-order-link")
        run("systemctl", "restart", "byw-order")
        verify(config)
        run("systemctl", "enable", "byw-order-link", "byw-order")
    except Exception:
        print("Restoring Order files. Inspect journalctl -u byw-order-link -u byw-order.")
        subprocess.run(["systemctl", "stop", "byw-order", "byw-order-link"])
        for path, content in previous.items():
            if content is None:
                path.unlink(missing_ok=True)
            else:
                write(path, content)
        run("systemctl", "daemon-reload")
        if previous[JAR]:
            run("systemctl", "start", "byw-order-link", "byw-order")
        raise


if __name__ == "__main__":
    deploy()
