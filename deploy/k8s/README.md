# Plain Kubernetes manifests
```sh
kubectl create namespace nexora
kubectl -n nexora create secret generic nexora-secrets \
  --from-literal=jwt-secret="$(openssl rand -base64 48)" \
  --from-literal=encryption-key="$(openssl rand -base64 32)" \
  --from-literal=db-password='...' --from-literal=redis-url='redis://:password@redis:6379'
kubectl apply -f deploy/k8s/nexora.yaml
```
Single backend replica by design (filesystem storage on an RWO volume). Scale out with the Helm chart using `storage.type=s3`.
