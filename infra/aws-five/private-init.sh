#!/bin/bash
set -eu
# Keep original HTTPS hostnames for signatures, SNI and certificate verification.
echo '10.0.1.10 ssm.${AWS::Region}.amazonaws.com ssmmessages.${AWS::Region}.amazonaws.com' >>/etc/hosts
if [ '@NODE@' = Payment ]; then echo '10.0.1.10 api.razorpay.com' >>/etc/hosts; fi
if [ '@NODE@' = Order ]; then echo '10.0.1.10 graph.facebook.com' >>/etc/hosts; fi
# Ubuntu cloud-init must not overwrite the entries at reboot.
echo 'manage_etc_hosts: false' >/etc/cloud/cloud.cfg.d/99-byw-hosts.cfg
if systemctl cat snap.amazon-ssm-agent.amazon-ssm-agent.service >/dev/null 2>&1; then
    systemctl restart snap.amazon-ssm-agent.amazon-ssm-agent.service
else
    systemctl restart amazon-ssm-agent
fi
