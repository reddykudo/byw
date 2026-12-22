#!/usr/bin/env bash
# Run on the edge via SSM, from a private staging directory with the reviewed files.
set -euo pipefail
uuid=${1:?tunnel UUID required}
[[ "$uuid" =~ ^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$ ]]
test -s "$uuid.json"
id cloudflared >/dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin cloudflared
install -d -m 0755 /etc/byw /etc/nginx/byw
install -m 0644 edge.crt ca.crt /etc/byw/
install -m 0600 edge.key /etc/byw/
install -m 0644 *.inc /etc/nginx/byw/
install -m 0644 byw.conf /etc/nginx/conf.d/byw.conf
nginx -t
systemctl reload nginx
install -d -m 0750 -g cloudflared /etc/cloudflared
install -m 0640 -g cloudflared "$uuid.json" /etc/cloudflared/
sed "s/TUNNEL_UUID/$uuid/g" tunnel.yml >/etc/cloudflared/config.yml
install -m 0644 byw-tunnel.service /etc/systemd/system/
runuser -u cloudflared -- /usr/local/bin/cloudflared tunnel --config /etc/cloudflared/config.yml ingress validate
systemctl daemon-reload
systemctl enable --now byw-tunnel.service
