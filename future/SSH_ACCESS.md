# Optional SSH access for ARSR

Keep Session Manager as the default. No changes are required at launch for future SSH access. Keep the EC2 role arsr-ec2-ssm-role, the NGINX SSM relay and the private routes. Neither option needs NAT, a new instance or public IPs on private hosts.

## Prepare while SSM works

1. Confirm each target is online in Session Manager in ap-southeast-2. Keep a working SSM shell open until login is verified. If SSH must work during an SSM outage, prepare keys and verify the SSH daemon before that outage.
2. On the Mac generate a dedicated passphrase-protected key per administrator. Use a fresh filename if this one already exists.

```sh
mkdir -p ~/.ssh
chmod 700 ~/.ssh
ssh-keygen -t ed25519 -f ~/.ssh/arsr-admin
cat ~/.ssh/arsr-admin.pub
```

3. In each target's SSM shell verify the Ubuntu login account and SSH server. If OpenSSH server is missing on a private host, include it in the AMI or install from approved offline packages. Confirm password login and root login are disabled before exposing any SSH listener.

```sh
id ubuntu
sudo /usr/sbin/sshd -t
sudo /usr/sbin/sshd -T | grep -E '^(passwordauthentication|permitrootlogin|pubkeyauthentication) '
sudo systemctl enable --now ssh
sudo ss -ltn 'sport = :22'
sudo ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub
```

4. Append only the public key to the target account. Replace the placeholder with the complete public line. Preserve existing keys. Never copy the private key to AWS, NGINX or Git.

```sh
sudo install -d -m 700 -o ubuntu -g ubuntu /home/ubuntu/.ssh
printf '\n%s\n' 'PASTE_PUBLIC_KEY_LINE_HERE' | sudo tee -a /home/ubuntu/.ssh/authorized_keys >/dev/null
sudo chown ubuntu:ubuntu /home/ubuntu/.ssh/authorized_keys
sudo chmod 600 /home/ubuntu/.ssh/authorized_keys
```

Record each host fingerprint through SSM and compare it on first SSH login. No instance rebuild or EC2 key-pair reassignment is needed for existing hosts.

## Preferred option — SSH over Session Manager

No security group changes. Install AWS CLI v2 and the Session Manager plugin on the Mac. Authenticate to the correct account. Grant the human operator permission to start sessions on the intended instances using AWS-StartSSHSession and to open their session data channel and end their own sessions. The EC2 role alone does not grant operator access.

Add this block to ~/.ssh/config before broad Host rules.

```sshconfig
Host i-*
    User ubuntu
    IdentityFile ~/.ssh/arsr-admin
    IdentitiesOnly yes
    ForwardAgent no
    ProxyCommand aws ssm start-session --region ap-southeast-2 --target %h --document-name AWS-StartSSHSession --parameters portNumber=%p
```

Use a narrower Host pattern or explicit instance IDs if the Mac manages other AWS environments. Replace INSTANCE_ID with the full EC2 ID, including i-.

```sh
aws sts get-caller-identity
ssh INSTANCE_ID 'hostname; whoami'
```

This depends on a working SSM agent and relay. Session Manager cannot log the contents of an encrypted SSH session.

## Fallback — SSH through the existing NGINX host

Use only if independent access from SSM is required. This increases exposure of the edge. Restrict access to the current trusted administrator public IPv4 address with a /32 mask. Never use 0.0.0.0/0 or ::/0 for SSH.

In the VPC console add only the needed TCP 22 rules. Preserve existing application rules.

| Group | Direction | Source or destination |
|---|---|---|
| arsr-nginx-sg | Inbound | Administrator public IPv4/32 |
| arsr-nginx-sg | Outbound | arsr-app-sg |
| arsr-nginx-sg | Outbound | arsr-db-sg |
| arsr-app-sg | Inbound | arsr-nginx-sg |
| arsr-db-sg | Inbound | arsr-nginx-sg |

For a single application, use its individual group in both directions instead of the shared application group. Check host firewalls too. The edge SSH daemon must allow local TCP forwarding to the intended private addresses on port 22. Restrict forwarding with PermitOpen where possible. No NGINX HTTP configuration or Cloudflare DNS change is needed.

Append to ~/.ssh/config, replacing EDGE_PUBLIC_IP with the current EC2 public IPv4. It can change after stop/start.

```sshconfig
Host arsr-edge
    HostName EDGE_PUBLIC_IP
    User ubuntu
    IdentityFile ~/.ssh/arsr-admin
    IdentitiesOnly yes
    ForwardAgent no

Host 10.0.11.11 10.0.11.12 10.0.12.13 10.0.12.20
    User ubuntu
    IdentityFile ~/.ssh/arsr-admin
    IdentitiesOnly yes
    ForwardAgent no
    ProxyJump arsr-edge
```

Verify from the Mac. Compare each host fingerprint with the recorded value.

```sh
ssh arsr-edge hostname
ssh 10.0.11.11 hostname  # Contributor
ssh 10.0.11.12 hostname  # Order
ssh 10.0.12.13 hostname  # Payment
ssh 10.0.12.20 hostname  # PostgreSQL
```

## Rollback

Verify a fresh SSM shell on every affected host. End SSH sessions, remove the added TCP 22 rules and any temporary host firewall exceptions. Remove only the added public key from each authorized_keys file if retiring SSH entirely. Revoke temporary IAM grants and remove corresponding Mac configuration. Verify new direct SSH connections fail and SSM still works.

[AWS SSH through Session Manager](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-getting-started-enable-ssh-connections.html) · [AWS EC2 public key management](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/replacing-key-pair.html)
