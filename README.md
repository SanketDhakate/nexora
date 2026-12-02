# NEXORA

Modular developer infrastructure platform — databases, a smart data router, auth, API keys, storage, realtime,
notifications, workflows, deployments, observability, AI infrastructure and billing — from one codebase that runs
as a cloud service or self-hosted. Spring Boot 3 / Java 25 backend, React + TypeScript console, PostgreSQL control plane.

> **Read [Verification status](#verification-status) before relying on anything here.** The backend was written in an
> environment that could not download Maven dependencies, so it has **not been compiled against its dependencies or run**.

## Modules
Database Cloud · Smart Data Router · Auth & Security (MFA, OAuth, project end-user auth) · API Management (scoped keys, rate limits, webhooks) ·
Storage (filesystem/S3, signed URLs) · Real-Time (WebSocket channels, presence) · Notifications (email/SMS/push, templates) ·
Workflow Automation (cron/webhook/event triggers) · Developer Tools (Java/JS/Python SDKs, CLI, templates) ·
DevOps & Deployment (dispatch to GitHub/GitLab or callback URL, domains) · Observability (metrics, logs, errors, monitors, alerts) ·
AI Infrastructure (gateway, RAG, MCP) · Organization & Billing.
Design, trade-offs and deviations from the original brief: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). REST/data-plane reference: [docs/API.md](docs/API.md). SDKs/CLI: [docs/SDKS.md](docs/SDKS.md).

## Quick start (Docker Compose)
```bash
cp .env.example .env          # replace every CHANGE_ME (see comments inside)
docker compose --env-file .env up --build
# console: http://localhost:8081   API: http://localhost:8080   Swagger: http://localhost:8080/swagger-ui.html
docker compose --profile s3 --profile observability up   # + MinIO, Prometheus, Grafana (:3001); needs the matching .env values
```

## Kubernetes / Terraform
`deploy/helm/nexora` (chart), `deploy/k8s/nexora.yaml` (plain manifests), `deploy/terraform` (Helm release + generated secrets). PostgreSQL and Redis are external.

## Local development
```bash
docker run -d --name nexora-pg -e POSTGRES_PASSWORD=nexora -e POSTGRES_USER=nexora -e POSTGRES_DB=nexora -p 5432:5432 pgvector/pgvector:pg16
cd backend && export NEXORA_DB_PASSWORD=nexora NEXORA_JWT_SECRET="$(openssl rand -base64 48)" NEXORA_ENCRYPTION_KEY="$(openssl rand -base64 32)" && mvn spring-boot:run
cd frontend && npm install && npm run dev        # http://localhost:5173, proxies API paths to :8080
```

## Tests
```bash
cd backend  && mvn verify          # unit + integration (Testcontainers needs Docker); or set NEXORA_TEST_DB_URL/_USER/_PASSWORD
cd frontend && npm test && npm run build
cd sdks/js && npm test             # node --test
cd sdks/python && python3 -m unittest discover -s tests
cd sdks/java && mkdir -p /tmp/o && javac -d /tmp/o $(find src -name '*.java') && java -cp /tmp/o com.nexora.sdk.SdkTest
cd sdks/cli && npm install && npm test
```

## Verification status
| Area | Status |
|---|---|
| Frontend | `tsc` clean, 19 Vitest tests pass, production build OK, `npm audit` 0 vulnerabilities |
| JS SDK / Python SDK / Java SDK / CLI | Tests pass against in-process mock servers (10 / 9 / 10 / 8). **Not** run against a real NEXORA backend |
| SQL | Migrations V1–V8 apply cleanly to PostgreSQL 16; 241 SQL statements embedded in the backend were `PREPARE`d against that schema |
| TOTP | RFC 6238 test vectors verified with a standalone harness |
| Backend Java | Passes a `javac` syntax-level check only. **Never compiled against Spring/Jackson/etc., never started** — expect compile and wiring fixes on first `mvn verify` |
| Backend tests | Written (unit + Testcontainers integration + security/isolation tests) but **not executed** |
| Docker Compose | `docker compose config` validates (with and without profiles); images never built, stack never started |
| Helm / K8s / Terraform | Written, **never rendered or applied** (no helm/kubectl/terraform available). K8s YAML parses |
| External services | No real SMTP, Twilio, GitHub/GitLab, S3/MinIO, or AI-provider calls have been exercised |
