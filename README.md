# Infralio

Modular developer infrastructure platform — databases, a smart data router, auth, API keys, storage, realtime,
notifications, workflows, deployments, observability, AI infrastructure and billing — from one codebase that runs
as a cloud service or self-hosted. Spring Boot 3 / Java 25 backend, React + TypeScript console, PostgreSQL control plane.

**Live demo:** https://16-4-199-132.sslip.io ([API docs](https://16-4-199-132.sslip.io/swagger-ui/index.html)). Please don't enter real data or credentials.

See [Verification status](#verification-status) for the environments and workflows that have been checked.

Existing installations and SDKs continue to use their current package names, `INFRALIO_*` configuration and API identifiers.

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
`deploy/helm/infralio` (chart), `deploy/k8s/infralio.yaml` (plain manifests), `deploy/terraform` (Helm release + generated secrets). PostgreSQL and Redis are external.

## AWS demo server
`deploy/aws/launch.sh` creates one EC2 instance that builds this repository and serves it over HTTPS through Caddy. Sign in with `aws login` first; the server costs money while it runs. Stopping and starting it changes its address.

## Local development
```bash
docker run -d --name infralio-pg -e POSTGRES_PASSWORD=infralio -e POSTGRES_USER=infralio -e POSTGRES_DB=infralio -p 5432:5432 pgvector/pgvector:pg16
cd backend && export INFRALIO_DB_PASSWORD=infralio INFRALIO_JWT_SECRET="$(openssl rand -base64 48)" INFRALIO_ENCRYPTION_KEY="$(openssl rand -base64 32)" && mvn spring-boot:run
cd frontend && npm install && npm run dev        # http://localhost:5173, proxies API paths to :8080
```

## Tests
```bash
cd backend  && mvn verify          # unit + integration (Testcontainers needs Docker); or set INFRALIO_TEST_DB_URL/_USER/_PASSWORD
cd frontend && npm test && npm run build
cd sdks/js && npm test             # node --test
cd sdks/python && python3 -m unittest discover -s tests
cd sdks/java && mkdir -p /tmp/o && javac -d /tmp/o $(find src -name '*.java') && java -cp /tmp/o com.infralio.sdk.SdkTest
cd sdks/cli && npm install && npm test
```

Run `npx playwright install chromium` and `npm run test:e2e` from `frontend` with a disposable console and backend running. The browser test creates a user, organization, project, and time-limited API key. The test opens `http://localhost:5173`; set `INFRALIO_E2E_URL` if the console uses another address, and include that address in the backend's `INFRALIO_CORS_ORIGINS`.

For password recovery, set `INFRALIO_CONSOLE_URL` to the public console URL and configure `INFRALIO_MAIL_MODE=smtp`, `INFRALIO_MAIL_FROM`, and the `INFRALIO_SMTP_*` settings. Local development can use `INFRALIO_MAIL_MODE=log` to view reset links in the backend log.

## Verification status
| Area | Status |
|---|---|
| Frontend | On Windows, all 19 Vitest tests passed and `npm run build` completed with a bundle-size warning. The dependency audit was last recorded in the original verification. |
| JS SDK / Python SDK / Java SDK / CLI | Tests pass against in-process mock servers (10 / 9 / 10 / 8). **Not** run against a real Infralio backend |
| SQL | Migrations V1–V8 apply cleanly to PostgreSQL 16; 241 SQL statements embedded in the backend were `PREPARE`d against that schema |
| TOTP | RFC 6238 test vectors verified with a standalone harness |
| Backend Java | Compiled with Maven and started against local PostgreSQL 16 on Windows. The API health endpoint returned `UP`, and the Vite proxy served the OpenAPI document. |
| Backend tests | All 69 tests passed with `mvn -o test` on Windows, using a fresh PostgreSQL 16 test database for integration tests. Flyway applied all eight migrations. |
| Docker Compose | Images built and the default stack (PostgreSQL, Redis, backend, console) runs on one AWS EC2 server. The browser onboarding test passes against it over HTTPS. The `s3` and `observability` profiles have not been started |
| Helm / K8s / Terraform | Written, **never rendered or applied** (no helm/kubectl/terraform available). K8s YAML parses |
| External services | No real SMTP, Twilio, GitHub/GitLab, S3/MinIO, or AI-provider calls have been exercised |

## Try it

1. Register an account in the console and create an organization and project.
2. In the project, choose **Create test key**, then **Run test request**. It writes and reads a value through the data API with a real API key.
3. Check tenant isolation: a key from a second account's project gets HTTP 404 for the first project's cache entries. See the [API reference](docs/API.md) for more routes and scopes.

Paid upgrades are not available yet; they need a payment provider integration.
