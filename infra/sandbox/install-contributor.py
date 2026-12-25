"""Ubuntu sandbox installer invoked by deploy-contributor.sh with a private SSH input stream."""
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

SERVICE = "byw-contributor"
CONFIG = Path("/etc/byw")
BASE = Path("/opt/byw/contributor")
UNIT = Path("/etc/systemd/system/byw-contributor.service")
ENV = CONFIG / "contributor.env"
CERT = BASE / "postgres.crt"
JAR = BASE / "app.jar"
DB = "172.31.43.97"
KEYS = ("ORDER_TO_CONTRIBUTOR_KEY", "CONTRIBUTOR_TO_ORDER_KEY", "CONTRIBUTOR_TO_PAYMENT_KEY")
REQUIRED = {"CONTRIBUTOR_DB_PASSWORD", "CONTRIBUTOR_AES_KEYS", "CONTRIBUTOR_AES_VERSION",
            "CONTRIBUTOR_EMAIL_HMAC_KEY", "CONTRIBUTOR_PHONE_HMAC_KEY"}


def run(*args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def ensure(condition, message):
    if not condition:
        raise SystemExit(message)


def values(text):
    result = {}
    for line in text.splitlines():
        name, separator, value = line.partition("=")
        ensure(separator and name not in result and re.fullmatch(r"[A-Z0-9_]+", name)
               and re.fullmatch(r"[A-Za-z0-9_:,=./?&-]+", value), "Unexpected configuration format")
        result[name] = value
    return result


def write(path, content, mode):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as output:
        output.write(content)
        os.fchmod(output.fileno(), mode)
    os.replace(output.name, path)


def get(port, path, headers=None):
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    try:
        connection.request("GET", path, headers=headers or {})
        response = connection.getresponse()
        if response.status != 200:
            raise RuntimeError("Local check failed: HTTP " + str(response.status))
        return json.loads(response.read())
    finally:
        connection.close()


def verify(config):
    for _ in range(60):
        try:
            if get(9081, "/actuator/health")["status"] == "UP":
                break
        except (OSError, RuntimeError, http.client.HTTPException):
            pass
        time.sleep(2)
    else:
        raise RuntimeError("Health check timed out")
    if get(8081, "/api/v1/public/contributors/dummyuser")["data"]["username"] != "dummyuser":
        raise RuntimeError("Profile check failed")
    result = get(8081, "/internal/v1/contributors/eligibility?username=dummyuser", {
        "X-Internal-API-Key": config["ORDER_TO_CONTRIBUTOR_KEY"], "X-Request-ID": str(uuid.uuid4())
    })["data"]
    print("Health UP, profile OK, payment eligible:", result["eligible"])


def deploy():
    os.umask(0o077)
    jar = Path("app.jar").read_bytes()
    ensure(hashlib.sha256(jar).hexdigest() == sys.argv[1], "JAR checksum mismatch")
    raw, marker, body = sys.stdin.read().partition("-----BEGIN CERTIFICATE-----")
    config = values(raw)
    ensure(marker and set(config) == REQUIRED, "Missing PostgreSQL certificate or configuration")
    certificate = (marker + body).encode()
    run("install", "-d", "-m", "700", str(CONFIG))
    run("install", "-d", "-m", "755", "/opt/byw", str(BASE))
    if ENV.exists():
        previous = values(ENV.read_text())
        ensure(all(previous.get(k) == config[k] for k in REQUIRED), "Secrets differ. Review rotation before redeploying.")
        for key in KEYS:
            config[key] = previous[key]
    else:
        for key in KEYS:
            config[key] = secrets.token_urlsafe(32)

    # Ubuntu's default PostgreSQL certificate is self-signed. Trust only this SSH-sourced certificate.
    with tempfile.NamedTemporaryFile(dir=CONFIG) as temp:
        temp.write(certificate)
        temp.flush()
        run("openssl", "verify", "-check_ss_sig", "-CAfile", temp.name, temp.name)
        check = run("psql", "-XAtw", "-h", DB, "-U", "contributor_runtime", "-d", "contributor_db",
                    "-c", "SELECT ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid() AND EXISTS "
                          "(SELECT FROM contributors WHERE username='dummyuser' AND status='ACTIVE' AND deleted_at IS NULL)",
                    env=dict(os.environ, PGSSLMODE="verify-ca", PGSSLROOTCERT=temp.name,
                             PGCONNECT_TIMEOUT="5", PGPASSWORD=config["CONTRIBUTOR_DB_PASSWORD"]),
                    text=True, stdout=subprocess.PIPE)
        ensure(check.stdout.strip() == "t", "Expected TLS and an active dummyuser")
    print("Encrypted runtime database login OK", flush=True)
    config.update(SPRING_PROFILES_ACTIVE="sandbox", CONTRIBUTOR_LOG_LEVEL="INFO",
                  ORDER_BASE_URL="http://127.0.0.1:8082", PAYMENT_BASE_URL="http://127.0.0.1:8083",
                  SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE="3", SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE="1",
                  SERVER_TOMCAT_THREADS_MAX="12", SERVER_TOMCAT_THREADS_MIN_SPARE="2",
                  CONTRIBUTOR_DB_URL=f"jdbc:postgresql://{DB}:5432/contributor_db?sslmode=verify-ca&sslrootcert={CERT}")
    if subprocess.run(["id", "-u", SERVICE], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode:
        run("useradd", "--system", "--user-group", "--no-create-home", "--shell", "/usr/sbin/nologin", SERVICE)
    images = "/var/lib/byw/contributor-images"
    run("install", "-d", "-m", "755", "/var/lib/byw")
    run("install", "-d", "-o", SERVICE, "-g", SERVICE, "-m", "750", images)
    unit = f"""[Unit]
Description=BYW Contributor sandbox
After=network-online.target
Wants=network-online.target
StartLimitIntervalSec=180
StartLimitBurst=3

[Service]
User={SERVICE}
Group={SERVICE}
WorkingDirectory={BASE}
EnvironmentFile={ENV}
ExecStart=/usr/bin/java -Xms48m -Xmx160m -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:+ExitOnOutOfMemoryError -jar {JAR}
Restart=on-failure
RestartSec=8
NoNewPrivileges=true
PrivateTmp=true
ProtectHome=true
ProtectSystem=strict
ReadWritePaths={images}
UMask=0027

[Install]
WantedBy=multi-user.target
"""
    files = {CERT: (certificate, 0o644), JAR: (jar, 0o644), UNIT: (unit.encode(), 0o644),
             ENV: ("".join(f"{k}={v}\n" for k, v in config.items()).encode(), 0o600)}
    old = {path: path.read_bytes() if path.exists() else None for path in files}
    ensure(all(value is not None for value in old.values()) or all(value is None for value in old.values()),
           "Partial prior deployment detected. Inspect existing files first.")
    try:
        for path, (content, mode) in files.items():
            write(path, content, mode)
        run("systemctl", "daemon-reload")
        run("systemctl", "restart", SERVICE)
        verify(config)
        run("systemctl", "enable", SERVICE)
    except Exception:
        print("Deployment failed. Restoring prior files. Inspect sudo journalctl -u byw-contributor -n 60.")
        subprocess.run(["systemctl", "stop", SERVICE])
        for path, content in old.items():
            if content is None:
                path.unlink(missing_ok=True)
            else:
                write(path, content, files[path][1])
        run("systemctl", "daemon-reload")
        if old[JAR] is not None:
            run("systemctl", "start", SERVICE)
        raise


if __name__ == "__main__":
    deploy()
