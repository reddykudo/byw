# BYW five-node sandbox | review before deployment

Sandbox deployment verified manually through phase 5.6. The provisioning template below is a reference design. Compare it with the running environment before reuse. See ../../README.md for release recovery and ../../md/OPERATOR_MANAGEMENT.md for current operator routes.

## Cost decision

If the budget is literally zero, stop after local validation. Five new EC2 instances, five EBS volumes, AMI snapshot storage, cross-AZ transfers and internet traffic can incur charges. Check credits, public IP allowances and regional prices in the billing account before execution. One AWS public IPv4 at $0.005/hour costs $3.65 for 730 hours before credits. T3 CPU credits use standard mode. No NAT gateway, NAT instance, load balancer, paid interface endpoints, Route 53 zone, public IP on private nodes, or sixth server. The edge uses an auto-assigned public IPv4 and the existing Cloudflare zone. The tunnel does not require a stable public IP. No extra subscription is assumed. SSM standard EC2 sessions use the regional public endpoints through the edge.

This layout spreads nodes over two AZs and still has single points of failure. DB loss affects all services. Edge loss affects ingress, internal API calls, Razorpay and private-node SSM. Cross-AZ bytes are inherent in this split. For a cheaper experiment, leave subnet B unused and redesign private IPs and dependent rules first. Do not promise a zero bill. No HA, live keys, settlement, automatic DNS takeover, or backup service.

## Routing

|Node|AZ / subnet|Address|Application|
|---|---|---|---|
|NGINX + cloudflared|A public 10.0.1.0/24|10.0.1.10 + public IPv4|Loopback 8180, private 443 and 9443|
|Contributor|A private 10.0.11.0/24|10.0.11.11|HTTPS 8081|
|Order|A private 10.0.11.0/24|10.0.11.12|HTTPS 8082|
|Payment|B private 10.0.12.0/24|10.0.12.13|HTTPS 8083|
|PostgreSQL 18|B private 10.0.12.0/24|10.0.12.20|TLS 5432, three databases|

All subnets have the implicit 10.0.0.0/16 local route. Only PublicRoutes has 0.0.0.0/0 to the IGW. Instance metadata requires IMDSv2. Security groups are stateful. The template uses separate rules to avoid circular dependencies. A loopback placeholder suppresses AWS default unrestricted outbound rules. Do not attach the VPC default group.

|From|To|Allowed TCP|
|---|---|---|
|Internet|Any instance|None, including SSH|
|sg-nginx|Internet|80/443 updates and TLS egress, 7844 to Cloudflare global IPv4 peers only|
|sg-nginx|sg-contributor, sg-order, sg-payment|8081, 8082, 8083 respectively|
|sg-app on all apps|sg-db|5432|
|sg-app|sg-nginx|9443 private APIs, 443 TLS relay|
|sg-db|sg-nginx|443 SSM TLS relay only|

The per-service groups enforce one inbound port per host. A shared inbound sg-app would permit all three ports on every app. For private HTTP clients all BASE_URL values use https://10.0.1.10:9443. NGINX checks the caller IP and route, then each API verifies the scoped key. No private location is in a public listener. Never open app ports to another app or route private calls through Cloudflare.

The edge stream listener on 10.0.1.10:443 uses TLS SNI to route only ssm and ssmmessages for the stack region, plus api.razorpay.com from Payment and graph.facebook.com from Order. TLS continues to the named upstream. Private hosts pin those names to the edge in /etc/hosts. No HTTP proxy variables, forwarding, NAT or public DNS changes. All other SNI goes to a closed loopback port. Use a current SSM agent (3.3.40.0 or newer) configured for standard regional IPv4 endpoints. This custom relay requires validation with your agent and AMIs. FIPS, dual-stack, legacy ec2messages, S3 downloads, patch manager, log exports and arbitrary internet access are outside this allowlist. If SSM fails on private nodes, use the edge SSM session to check DNS, stream config and 443 connectivity. Troubleshoot before installing apps. Do not open SSH or add a default route. Use prebuilt AMIs or offline package bundles for updates.

## Offline review

Run from the repository root using Bash, Python 3, AWS CLI v2, Session Manager plugin and cloudflared. The first block only needs Python, Bash and optionally cfn-lint.

```bash
python3 infra/aws-five/check.py
# Optional loopback smoke test requires NGINX with the real IP module.
(cd infra/aws-five && python3 check-ingress.py)
python3 infra/aws-five/stack.py > /tmp/byw-five.json
for f in infra/aws-five/*.sh; do bash -n "$f" || exit 1; done
cfn-lint -r ap-southeast-2 -t /tmp/byw-five.json
```

Review the IP list against Cloudflare's firewall page before launch. The connector forces HTTP/2 over TCP 7844. To use QUIC you must separately authorize UDP 7844. No inbound tunnel port is needed.

## AWS CLI after budget approval

Use an isolated sandbox account with MFA. The example region is Sydney, matching the previous sandbox. Supply trusted Ubuntu 24.04 amd64 AMIs in that region with root /dev/sda1, current enabled SSM agent, cloud-init, Python 3, no credentials or old data. App image needs Java 21, keytool and ca-certificates-java. Database image needs PostgreSQL 18/main, a fresh local cluster, and Debian postgresql-common. Neither private image downloads dependencies on boot. Check minimum root sizes. The edge AMI comes from Canonical's public SSM parameter. Ensure the admin has restricted CloudFormation, IAM pass-role, EC2 and SSM permissions in this sandbox.

```bash
export AWS_REGION=ap-southeast-2
export AWS_DEFAULT_REGION="$AWS_REGION"
export EXPECTED_ACCOUNT=REPLACE_WITH_ACCOUNT_ID
export APP_AMI=ami-REPLACE_JAVA21 DB_AMI=ami-REPLACE_POSTGRES18
export DISK_GIB=12
aws sts get-caller-identity
aws ec2 describe-vpcs --query 'Vpcs[].CidrBlock'
bash infra/aws-five/plan.sh
```

The plan creates an unexecuted CREATE change set and a REVIEW_IN_PROGRESS stack shell. Check the instance types, image owners, subnet placement, IAM actions, disk size and costs. In AWS Console use CloudFormation → byw-five → Change sets → review-five. Cancel the preview with `aws cloudformation delete-change-set --stack-name byw-five --change-set-name review-five`. The following separate command starts billable resources. Do not run during review.

```bash
aws cloudformation execute-change-set --stack-name byw-five --change-set-name review-five
aws cloudformation wait stack-create-complete --stack-name byw-five
bash infra/aws-five/verify.sh
node_id() {
  aws cloudformation describe-stacks --stack-name byw-five --query "Stacks[0].Outputs[?OutputKey=='${1}Id'].OutputValue" --output text
}
aws ssm start-session --target "$(node_id Edge)"
```

On the edge check `sudo cloud-init status --wait`, `sudo nginx -t`, `sudo ss -lntp` and `sudo nginx -V`. Expect stream with ssl_preread, HTTP realip, private 443 and no public HTTP listener. The agent may need a few minutes to retry after edge initialization. In Console check Systems Manager → Fleet Manager for five online instances. Check VPC → Route tables, Security groups, NAT gateways and Endpoints against the tables above. The stack reaching CREATE_COMPLETE does not prove SSM or user-data success.

## Prepare software privately

Build outside AWS. Use a new private directory outside Git. The arsr-contributor Worker uses a zone route contributor.arsr.shop/* over the proxied tunnel CNAME. Its static assets serve the UI. Only allowlisted API, webhook and image requests reach the tunnel via same-zone fetch. Keep the Worker off Custom Domains on this hostname. No PUBLIC_API_ORIGIN or VPC binding is needed.


```bash
set -eu
umask 077
B=$(mktemp -d)
mkdir -p "$B"/{edge,contributor,order,payment,database}
for pair in contributor:contributor_service order:order_service payment:payment_processing; do
  n=${pair%:*}
  src=services/${pair#*:}
  mvn -B -Psandbox -f "$src/pom.xml" clean package -DskipTests
  cp "$src"/target/*-SNAPSHOT.jar "$B/$n/$n.jar"
  cp infra/aws-five/{byw@.service,install-app.sh} "$B/$n/"
done
cp infra/aws-five/{byw.conf,*.inc,tunnel.yml,byw-tunnel.service,install-edge.sh} "$B/edge/"
cp infra/{init/01-databases.sql,aws-five/install-db.sh} "$B/database/"
```

Run regression tests separately before exposing the tunnel. Require a private CA you control. Supply PEM chains and unencrypted owner-only PKCS#8 host keys on encrypted disks. Use serverAuth certificates. Keep the CA signing key off all five hosts. Never reuse a public-domain key. Stage exactly these files alongside each bundle.

|Bundle|TLS material|Certificate SAN|
|---|---|---|
|edge|ca.crt, edge.crt, edge.key|IP:10.0.1.10|
|contributor|ca.crt, contributor.crt, contributor.key|DNS:contributor, IP:10.0.11.11|
|order|ca.crt, order.crt, order.key|DNS:orders, IP:10.0.11.12|
|payment|ca.crt, payment.crt, payment.key|DNS:payment, IP:10.0.12.13|
|database|database.crt, database.key|IP:10.0.12.20, IP:127.0.0.1|

If you already have an offline sandbox CA, the following example uses OpenSSL 3 on the trusted workstation. Supply CA_CERT and CA_KEY paths to that CA. The example assumes a directly trusted signing CA. Use your PKI's normal process for an intermediate chain. These commands are for future deployment only.

```bash
: "${CA_CERT:?}" "${CA_KEY:?}"
issue_leaf() {
  local node="$1" san="$2" dir="$B/$1"
  test ! -e "$dir/$node.key" || return 1
  openssl req -new -newkey rsa:3072 -nodes -subj "/CN=$node" \
    -keyout "$dir/$node.key" -out "$B/$node.csr"
  printf 'subjectAltName=%s\nbasicConstraints=critical,CA:FALSE\nextendedKeyUsage=serverAuth\n' "$san" > "$B/$node.ext"
  openssl x509 -req -in "$B/$node.csr" -CA "$CA_CERT" -CAkey "$CA_KEY" \
    -set_serial "0x$(openssl rand -hex 16)" -days 90 -sha256 -extfile "$B/$node.ext" -out "$dir/$node.crt"
  openssl verify -CAfile "$CA_CERT" "$dir/$node.crt"
  cp "$CA_CERT" "$dir/ca.crt"
}
issue_leaf edge IP:10.0.1.10
issue_leaf contributor DNS:contributor,IP:10.0.11.11
issue_leaf order DNS:orders,IP:10.0.11.12
issue_leaf payment DNS:payment,IP:10.0.12.13
issue_leaf database IP:10.0.12.20,IP:127.0.0.1
```

Create a mode 0600 service.env file named for each app, for example $B/payment/payment.env. Use systemd EnvironmentFile syntax, one assignment per line. Reuse existing versioned encryption keys when restoring an existing database. Rotate the previously shared test credentials. No secrets in CloudFormation, user data, Git, AWS CLI arguments or shell history.

- contributor.env needs CONTRIBUTOR_DB_PASSWORD, CONTRIBUTOR_AES_VERSION, CONTRIBUTOR_AES_KEYS, CONTRIBUTOR_EMAIL_HMAC_KEY, CONTRIBUTOR_PHONE_HMAC_KEY, ORDER_TO_CONTRIBUTOR_KEY, CONTRIBUTOR_TO_ORDER_KEY, CONTRIBUTOR_TO_PAYMENT_KEY. Operator review uses the optional pair OPERATOR_TO_CONTRIBUTOR_KEY and CONTRIBUTOR_OPERATOR_ID privately.
- order.env needs ORDER_DB_PASSWORD, ORDER_AES_VERSION, ORDER_AES_KEYS, ORDER_CURSOR_HMAC_KEY, ORDER_TO_CONTRIBUTOR_KEY, ORDER_TO_PAYMENT_KEY, CONTRIBUTOR_TO_ORDER_KEY, PAYMENT_TO_ORDER_KEY.
- Leave WHATSAPP_ENABLED=false on Order until the approved template and consent flow are verified. Configure WHATSAPP_GRAPH_VERSION, WHATSAPP_PHONE_NUMBER_ID, WHATSAPP_ACCESS_TOKEN, WHATSAPP_TEMPLATE and WHATSAPP_LANGUAGE privately before enabling. Only Order can reach the Meta relay.
- payment.env needs PAYMENT_DB_PASSWORD, ORDER_TO_PAYMENT_KEY, CONTRIBUTOR_TO_PAYMENT_KEY, PAYMENT_TO_ORDER_KEY, approved GATEWAY_FEE_BPS and GATEWAY_TAX_BPS, RAZORPAY_KEY_ID (rzp_test_ only), RAZORPAY_KEY_SECRET and distinct RAZORPAY_WEBHOOK_SECRET.

Match each directional key only on its caller and recipient. Use the repository's required key formats. The installer adds actual bind addresses, sandbox profiles, TLS settings and verified JDBC URLs. Management stays on loopback. No migration passwords on app instances.
## One Cloudflare tunnel

Use the existing arsr.shop zone with proxied DNS, Universal SSL and HTTPS enforcement. Check existing Custom Domains and routes for contributor.arsr.shop before cutover. Run on the trusted workstation. For another domain update both tunnel.yml and byw.conf, including the Origin map. Use a locally managed named tunnel. No quick tunnel, dashboard token or private Worker binding is needed.

```bash
cloudflared tunnel login
cloudflared tunnel create byw-five
cloudflared tunnel list
export TUNNEL_ID=REPLACE_WITH_UUID
install -m 0600 "$HOME/.cloudflared/$TUNNEL_ID.json" "$B/edge/$TUNNEL_ID.json"
```

Keep cert.pem on the workstation. Copy only the named tunnel JSON to the edge. Disable the previous temporary webhook in Razorpay before configuring the permanent Test Mode URL.

## Transfer without an SSH listener

Use Systems Manager on trusted, single-tenant sandbox hosts. Restrict session and port-forward permissions to the assigned administrators. Anyone with administrative SSM access can read host secrets. Do not put private content in Run Command. The following one-shot procedure uses loopback only. On the workstation select a matching pair and run in Bash for each bundle (Database/database, Contributor/contributor, Order/order, Payment/payment, Edge/edge).

```bash
NODE=Database
PART=database
tar -C "$B/$PART" -czf "$B/$PART.tgz" .
shasum -a 256 "$B/$PART.tgz"
TARGET=$(node_id "$NODE")
aws ssm start-session --target "$TARGET"
```

In that session on the EC2 node, run the receiver. Only run it for the transfer. Use a fresh destination. It refuses an existing archive.

```bash
sudo install -d -m 0700 /root/byw-stage
sudo python3 - <<'PY'
import os, socket, shutil
os.umask(0o077)
with socket.socket() as listener:
    listener.bind(("127.0.0.1", 19443))
    listener.settimeout(180)
    listener.listen(1)
    conn, _ = listener.accept()
    with conn, conn.makefile("rb") as data, open("/root/byw-stage/input.tgz","xb") as output:
        conn.settimeout(120)
        shutil.copyfileobj(data,output)
PY
sudo sha256sum /root/byw-stage/input.tgz
```

In another local terminal set the same AWS profile, region, TARGET, B and PART. Use the actual paths and instance ID from the first terminal. Run the forward, wait for "Waiting for connections", then send the file. Terminate only that forwarding session afterward.

```bash
aws ssm start-session --target "$TARGET" --document-name AWS-StartPortForwardingSession \
  --parameters '{"portNumber":["19443"],"localPortNumber":["19443"]}' &
FORWARD_PID=$!
# Once the forward is ready
python3 - "$B/$PART.tgz" <<'PY'
import socket,sys
with socket.create_connection(("127.0.0.1",19443),timeout=120) as sock, open(sys.argv[1],"rb") as f:
    sock.sendfile(f)
    sock.shutdown(socket.SHUT_WR)
PY
kill -INT "$FORWARD_PID"
```

Compare hashes before unpacking. On each node enter `sudo -i`, then `cd /root/byw-stage && tar -xzf input.tgz`. Keep each bundle private and retire the temporary copies after verification.

## Initialize and migrate

On the empty, dedicated database host only, run `bash install-db.sh` as root. This replaces the fresh cluster's pg_hba.conf after saving the original. Enter six private passwords at the prompts. Never bootstrap a restored cluster. Confirm the cluster uses Ubuntu PostgreSQL 18/main and the certificate is valid. Check `sudo -u postgres psql -X -c 'SHOW ssl'` and `sudo -u postgres psql -X -c 'SHOW listen_addresses'`.

On the workstation forward the DB loopback listener with SSM. Leave this session running just for migrations.

```bash
aws ssm start-session --target "$(node_id Database)" --document-name AWS-StartPortForwardingSession \
  --parameters '{"portNumber":["5432"],"localPortNumber":["15432"]}'
```

In a second Bash terminal at the repo root use the same B variable (an absolute path without spaces). The database certificate must include 127.0.0.1 for this tunnel. Stop the forward with Ctrl+C after verification.

```bash
set -eu
for pair in contributor:contributor_service order:order_service payment:payment_processing; do
  n=${pair%:*}
  export FLYWAY_USER="${n}_migration"
  export FLYWAY_URL="jdbc:postgresql://127.0.0.1:15432/${n}_db?sslmode=verify-full&sslrootcert=$B/edge/ca.crt"
  read -rs -p "$FLYWAY_USER password: " FLYWAY_PASSWORD
  echo
  export FLYWAY_PASSWORD
  mvn -B -Psandbox -f "services/${pair#*:}/pom.xml" flyway:migrate flyway:validate
  unset FLYWAY_PASSWORD
done
```

Payment only — optional `PAYMENT_WEBHOOK_CLOCK_SKEW_SECONDS=2` in `/etc/byw/payment.env` sets the maximum lead of a signed terminal webhook over database receipt. Default 2 whole seconds, accepted range 0–30. Zero restores strict receipt ordering. After replacing the Payment JAR or changing this value, restart `byw@payment` and check the `webhook_timing_configured` journal entry. Pending events use the setting on retry. Exhausted events require operator review. See [Payment sandbox](../../services/payment_processing/SANDBOX.md).

On each matching app server run exactly one command as root from /root/byw-stage.

```bash
bash install-app.sh contributor
# On Order
bash install-app.sh order
# On Payment
bash install-app.sh payment
```

These are initial installs. Before updates verify backups and use an explicit service restart. For each app replace the example name and port below with contributor/9081, order/9082 or payment/9083.

```bash
systemctl is-active byw@payment
journalctl -u byw@payment -n 40 --no-pager
curl -fsS http://127.0.0.1:9083/actuator/health
getent hosts api.razorpay.com
curl --connect-timeout 5 -sS -o /dev/null -w '%{http_code}\n' https://api.razorpay.com/v1/orders
```

Run the last two commands only on Payment. Expect 10.0.1.10 and a provider authentication error without credentials. Never use -k. On the DB check `sudo -u postgres psql -c "SELECT datname,usename,client_addr,ssl FROM pg_stat_activity JOIN pg_stat_ssl USING(pid) WHERE client_addr IS NOT NULL"`.

## Edge installation and checks

On the edge in /root/byw-stage as root use the approved release version and independently verified SHA-256 digest of the linux-amd64 binary from Cloudflare's releases. If GitHub is restricted, transfer the verified binary in the edge bundle instead. No secret CLI token.

```bash
export VERSION=REPLACE_VERSION
export SHA256=REPLACE_VERIFIED_SHA256
export TUNNEL_ID=REPLACE_WITH_UUID
curl -fLsS --proto '=https' --proto-redir '=https' \
  "https://github.com/cloudflare/cloudflared/releases/download/$VERSION/cloudflared-linux-amd64" -o cloudflared
echo "$SHA256  cloudflared" | sha256sum -c -
install -m 0755 cloudflared /usr/local/bin/cloudflared
bash install-edge.sh "$TUNNEL_ID"
systemctl is-active nginx byw-tunnel
journalctl -u byw-tunnel -n 25 --no-pager
curl -fsS http://127.0.0.1:20241/ready
curl -i -H 'Host: contributor.arsr.shop' http://127.0.0.1:8180/api/v1/appreciation-items
curl -i -H 'Host: contributor.arsr.shop' http://127.0.0.1:8180/internal/v1/payments/orders
curl -i -H 'Host: contributor.arsr.shop' http://127.0.0.1:8180/actuator/health
```

Require a successful catalogue response (possibly empty) and two 404s. From Order, check `curl --cacert /etc/byw/ca.crt -i https://10.0.1.10:9443/internal/v1/contributors/eligibility` as root. Expect 401 without key. A direct TCP connection from Order to 10.0.11.11:8081 must time out. DB and all private hosts must have no public IP. Verify that no instance accepts port 22. Verify separate client IP budgets through the Worker and tunnel. Only loopback cloudflared supplies CF-Connecting-IP. NGINX overwrites forwarding headers and request IDs. Only the edge address is trusted by Tomcat. Check GET /images/contributors/{uuid-v4}.webp against a current active profile and verify 404 after replacement. The app reads its private image directory with no shared mount. Dashboard HTML is served by arsr-contributor. Anonymous GET /api/v1/contributors/me must return 401 through NGINX. Internal and operator routes must remain inaccessible.

After local checks and staging the Worker route, detach any old Worker Custom Domain on the hostname and publish tunnel DNS in the same maintenance window. A brief interruption is possible. Do not overwrite existing records. Ensure HTTPS-only access and no edge caching for /api/* and /images/*. Keep challenges, redirects and body transformations off the signed webhook route. Never disable security for the whole zone.

```bash
cloudflared tunnel route dns "$TUNNEL_ID" contributor.arsr.shop
curl -i https://contributor.arsr.shop/api/v1/appreciation-items
curl -i https://contributor.arsr.shop/actuator/health
curl -i https://contributor.arsr.shop/internal/v1/contributors/eligibility
curl -i -X POST https://contributor.arsr.shop/api/v1/webhooks/razorpay
```

Expect 200, 404, 404 and 400 for the unsigned POST. In Razorpay **Test Mode** use https://contributor.arsr.shop/api/v1/webhooks/razorpay with the same private webhook secret on Payment. Select payment.captured, payment.failed, payment.authorized and order.paid. The user-approved timing policy still requires a matching signed terminal event and independent provider confirmation. Check actual delivery, verified timestamp, ledger, Order acknowledgement and receipt before considering the flow complete. Do not retry previous captured payments. Seed the catalogue and dummy contributor only through separate authorized sandbox workflows.

## Shutdown and limits

Disable the test webhook and remove only the newly created DNS records before retiring the tunnel. The template uses disposable encrypted root volumes with DeleteOnTermination. Stack deletion or instance replacement destroys local database and image data. Export and restore-test backups first. Stopping instances still bills volumes and retained images. Refresh SSM, cloudflared addresses, security updates and certificates regularly. Operate only in sandbox until HA, backups, monitoring, failover, image publication and end-to-end verification are addressed.

## Reference checks

- [AWS public IPv4 pricing](https://aws.amazon.com/vpc/pricing/) and [Systems Manager pricing](https://aws.amazon.com/systems-manager/pricing/)
- [AWS Systems Manager endpoints](https://docs.aws.amazon.com/systems-manager/latest/userguide/setup-create-vpc.html) and [Session Manager connection methods](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-working-with-sessions-start.html)
- [Security group references](https://docs.aws.amazon.com/vpc/latest/userguide/security-group-rules.html)
- [Cloudflare Tunnel firewall addresses](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/configure-tunnels/tunnel-with-firewall/) and [local tunnel management](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/do-more-with-tunnels/local-management/create-local-tunnel/)
- [NGINX TLS SNI preread](https://nginx.org/en/docs/stream/ngx_stream_ssl_preread_module.html)

## Dashboard rollout on contributor.arsr.shop

Back up the installed edge files. Stage the reviewed byw.conf under /etc/nginx/conf.d/ and contributor.inc and public.inc under /etc/nginx/byw/ as a single change. Preserve the running tunnel configuration, certificates and stream listener. Run `sudo nginx -t && sudo systemctl reload nginx`. Test `curl -i -H 'Host: contributor.arsr.shop' http://127.0.0.1:8180/api/v1/contributors/me` without credentials (401). Check catalogue (200), internal eligibility (404) and actuator (404). Restore all three previous files and retest before reloading if checks fail.

Deploy the combined frontend/arsr-contributor build after these checks. Do not add dashboard-specific Worker routes. Keep arsr-contributor on contributor.arsr.shop/* and retain the proxied tunnel CNAME. Verify same-origin login, CSRF, history, uploads and logout in a sandbox browser. No new hostname or additional AWS instance is required.
