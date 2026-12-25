# Order sandbox on Ubuntu 26.04

Run `bash infra/sandbox/deploy-order.sh` on the build Mac. It prompts for the public SSH names of the database, Contributor and Order servers in that order. The login is ubuntu. The database key defaults to ~/Downloads/ayw.pem. Set BYW_APP_KEY or BYW_ORDER_KEY to the appropriate local key file path when different. Check host fingerprints before accepting a new SSH host.

## Network prerequisites

All hosts must support SSH from the Mac and noninteractive sudo. Keep the existing Contributor database rule. Add these private ingress rules in the same VPC. Check that other attached security groups do not allow broader access.

| Destination | Source | TCP |
| --- | --- | --- |
| PostgreSQL 172.31.43.97 | 172.31.47.237/32 | 5432 |
| Contributor 172.31.41.143 | 172.31.47.237/32 | 22 |

Order needs outbound access to these targets and Ubuntu package repositories. No public Java or PostgreSQL ports are required. On the database host the launcher adds a hostssl rule for order_runtime and reloads pg_hba.conf. It uses the PostgreSQL TLS certificate obtained over SSH and verify-ca, which checks trust without matching the IP to a hostname.

## Connections and credentials

The Order host runs byw-order-link as a dedicated user. Its SSH key is restricted to the Order private IP and loopback forwards on the Contributor host. Contributor keeps its existing Order URL on 127.0.0.1:8082. Order reaches Contributor on 127.0.0.1:8081. Contributor is not restarted. Keep sshd GatewayPorts disabled on Contributor. The reverse forward also makes the Order catalogue reachable by the existing Cloudflare connector. No public route is added during installation.

The script installs Java 21, PostgreSQL client tools, and a 1 GiB swap file when swap is absent. It starts byw-order on loopback 8082 with management on 9082. Back up /etc/byw/order.env securely before accepting any order data. AES and HMAC keys are needed for stored data. The installer refuses to generate new keys if orders exist. Payment is reserved on localhost:8083 until a private Payment connection is configured. Price preview and checkout depend on it.

## Checks and recovery

On Order run `systemctl is-active byw-order-link byw-order`, `curl -fsS http://127.0.0.1:9082/actuator/health`, and `sudo journalctl -u byw-order-link -u byw-order -n 60 --no-pager`. On Contributor run `curl -fsS http://127.0.0.1:8082/api/v1/appreciation-items`. Never paste environment files or keys into chat.

Startup failures restore the prior Order unit, certificate, host key pin, environment and JAR when available. OS packages, swap, service identities, restricted SSH authorization and database access persist. A failed final reverse-route check leaves the services installed for diagnosis.
