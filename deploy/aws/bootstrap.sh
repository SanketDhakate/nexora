#!/bin/bash
# EC2 first-boot script (Ubuntu 24.04): builds and starts Infralio behind Caddy with HTTPS.
# Log: /var/log/infralio-bootstrap.log   Secrets are generated here and stay in /opt/infralio/.env.
set -euo pipefail
exec > >(tee -a /var/log/infralio-bootstrap.log) 2>&1

# Swap gives the Maven and Vite builds headroom on a 4 GB machine.
if [ ! -f /swapfile ]; then
  fallocate -l 4G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y docker.io docker-compose-v2 docker-buildx git curl openssl
systemctl enable --now docker

[ -d /opt/infralio ] || git clone --depth 1 https://github.com/SanketDhakate/nexora.git /opt/infralio
cd /opt/infralio

TOKEN=$(curl -fsS -X PUT http://169.254.169.254/latest/api/token -H 'X-aws-ec2-metadata-token-ttl-seconds: 300')
IP=$(curl -fsS -H "X-aws-ec2-metadata-token: $TOKEN" http://169.254.169.254/latest/meta-data/public-ipv4)
SITE_HOST="${IP//./-}.sslip.io"

if [ ! -f .env ]; then
  umask 077
  cat > .env <<ENV
POSTGRES_DB=infralio
POSTGRES_USER=infralio
POSTGRES_PASSWORD=$(openssl rand -hex 24)
REDIS_PASSWORD=$(openssl rand -hex 24)
INFRALIO_JWT_SECRET=$(openssl rand -base64 48 | tr -d '\n')
INFRALIO_ENCRYPTION_KEY=$(openssl rand -base64 32)
INFRALIO_PUBLIC_URL=https://$SITE_HOST
INFRALIO_CONSOLE_URL=https://$SITE_HOST
INFRALIO_CORS_ORIGINS=https://$SITE_HOST
INFRALIO_ALLOW_PRIVATE_HOSTS=false
# Compose requires these even though the s3 and observability profiles stay off.
INFRALIO_S3_ACCESS_KEY=infralio
INFRALIO_S3_SECRET_KEY=$(openssl rand -hex 24)
INFRALIO_METRICS_TOKEN=$(openssl rand -hex 24)
GRAFANA_ADMIN_PASSWORD=$(openssl rand -hex 24)
ENV
  umask 022
fi

cat > docker-compose.override.yml <<YAML
services:
  backend:
    mem_limit: 1800m
  caddy:
    image: caddy:2-alpine
    restart: unless-stopped
    command: ["caddy", "reverse-proxy", "--from", "$SITE_HOST", "--to", "console:8080"]
    ports: ["80:80", "443:443"]
    volumes: ["caddydata:/data"]
    depends_on: [console]
volumes:
  caddydata:
YAML

docker compose config -q
# Ready-made images download during the build; our two images build one at a time to limit peak memory.
docker compose pull -q postgres redis caddy & PULL=$!
docker compose build backend
docker compose build console
wait "$PULL"
docker compose up -d
echo "INFRALIO_READY https://$SITE_HOST"
