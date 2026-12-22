#!/usr/bin/env bash
# Run only on the corresponding app machine in a private staging directory.
set -euo pipefail
service=${1:?contributor, order or payment}
case "$service" in
  contributor) address=10.0.11.11; suffix=1; variable=CONTRIBUTOR; profiles=sandbox ;;
  order) address=10.0.11.12; suffix=2; variable=ORDER; profiles=sandbox,razorpay-test ;;
  payment) address=10.0.12.13; suffix=3; variable=PAYMENT; profiles=sandbox,razorpay-test ;;
  *) exit 2 ;;
esac
ip -4 addr show | grep -Fq "inet $address/"
test -s "$service.env"
id byw >/dev/null 2>&1 || useradd --system --home-dir /var/lib/byw --shell /usr/sbin/nologin byw
install -d -m 0750 -o root -g byw /etc/byw /opt/byw
install -d -m 0750 -o byw -g byw /var/lib/byw
install -m 0640 -g byw ca.crt "$service.crt" "$service.key" /etc/byw/
install -m 0640 -g byw "$service.jar" /opt/byw/
# Keep existing public roots for the Razorpay HTTPS client.
cp -L /etc/ssl/certs/java/cacerts /etc/byw/truststore
keytool -importcert -noprompt -alias byw-root -file ca.crt -keystore /etc/byw/truststore -storepass changeit
chown root:byw /etc/byw/truststore
chmod 0640 /etc/byw/truststore
install -m 0600 "$service.env" /etc/byw/
cat >>"/etc/byw/$service.env" <<ENV

SPRING_PROFILES_ACTIVE=$profiles
APP_TRUSTED_INGRESS=true
SERVER_FORWARDHEADERSSTRATEGY=native
SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES=10.0.1.10/32
SERVER_ADDRESS=$address
SERVER_PORT=808$suffix
SERVER_SSL_ENABLED=true
SERVER_SSL_CERTIFICATE=file:/etc/byw/$service.crt
SERVER_SSL_CERTIFICATEPRIVATEKEY=file:/etc/byw/$service.key
MANAGEMENT_SERVER_ADDRESS=127.0.0.1
MANAGEMENT_SERVER_PORT=908$suffix
MANAGEMENT_SERVER_SSL_ENABLED=false
SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE=4
SPRING_DATASOURCE_HIKARI_MINIMUMIDLE=1
SPRING_SERVLET_MULTIPART_MAXFILESIZE=5MB
SPRING_SERVLET_MULTIPART_MAXREQUESTSIZE=6MB
${variable}_DB_URL="jdbc:postgresql://10.0.12.20:5432/${service}_db?sslmode=verify-full&sslrootcert=/etc/byw/ca.crt"
CONTRIBUTOR_BASE_URL=https://10.0.1.10:9443
ORDER_BASE_URL=https://10.0.1.10:9443
PAYMENT_BASE_URL=https://10.0.1.10:9443
CONTRIBUTOR_LOG_LEVEL=INFO
ORDER_LOG_LEVEL=INFO
PAYMENT_LOG_LEVEL=INFO
ENV
install -m 0644 byw@.service /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now "byw@$service"
