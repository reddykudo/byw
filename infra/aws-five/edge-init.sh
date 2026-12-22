#!/bin/bash
set -eu
# For Ubuntu AMIs. Preserve package signing. No incoming public listeners.
export DEBIAN_FRONTEND=noninteractive
apt-get -o Acquire::Retries=4 update
apt-get -o Acquire::Retries=4 install -y nginx libnginx-mod-stream curl ca-certificates
unlink /etc/nginx/sites-enabled/default || true
cat >/etc/nginx/byw-stream.conf <<'STREAM'
@STREAM@
STREAM
grep -qxF 'include /etc/nginx/byw-stream.conf;' /etc/nginx/nginx.conf ||
    echo 'include /etc/nginx/byw-stream.conf;' >>/etc/nginx/nginx.conf
nginx -t
systemctl enable nginx
systemctl restart nginx
