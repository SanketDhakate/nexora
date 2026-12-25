# Infralio Helm chart

Not bundled: PostgreSQL 16 (pgvector optional) and Redis. Use managed services or operators.

```sh
kubectl create namespace infralio
kubectl -n infralio create secret generic infralio-secrets \
  --from-literal=jwt-secret="$(openssl rand -base64 48)" \
  --from-literal=encryption-key="$(openssl rand -base64 32)" \
  --from-literal=db-password='...' \
  --from-literal=redis-url='redis://:password@redis:6379' \
  --from-literal=metrics-token="$(openssl rand -hex 24)"
helm upgrade --install infralio ./deploy/helm/infralio -n infralio -f my-values.yaml
```

Guard rails enforced at render time: `storage.type=filesystem` and `redis.enabled=false` are rejected with more than one backend replica.
The `encryption-key` protects stored connection strings and provider keys: back it up and never rotate it without re-encrypting data.
