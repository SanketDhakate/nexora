# NEXORA architecture

Modular monolith: one Spring Boot application, packages are the seams. One codebase serves cloud and self-hosted
(`NEXORA_DEPLOYMENT_MODE`). See the README's *Verification status* — the backend has not been compiled against its dependencies or run.

## 1. Planes
* **Control plane** — console REST API `/api/v1/**`, JWT-authenticated users, org/project RBAC (VIEWER < DEVELOPER < ADMIN < OWNER). Tenant = organization.
* **Data plane** — `/data/v1/**` and `/mcp`, authenticated by project API keys (`nxk_…`, SHA-256-hashed at rest, per-key scopes, per-key rate limit). Two Spring Security chains: `@Order(0)` metrics, `@Order(1)` data plane, `@Order(2)` JWT console.
* **Public callbacks** — `/public/**` (webhook triggers, deployment callbacks, signed storage URLs), each guarded by an unguessable token or signature.

## 2. Packages (`backend/src/main/java/com/nexora/platform`)
| Package | Responsibility |
|---|---|
| `common` | RFC 7807 errors, AES-256-GCM `CryptoService`, `HostGuard` (SSRF), `Rows` (JDBC helper), plan policy, usage metering, rate limiting |
| `identity` | users, login, rotating refresh tokens, TOTP MFA, OAuth login, account/session endpoints, security chains |
| `org`, `project`, `apikey`, `audit`, `overview` | tenancy, projects/environments, API keys, append-only audit log |
| `databases`, `router` | connection registry (credentials encrypted), schema/stats/query/migrations/backups; Smart Data Router (rules, failover for reads, result cache) |
| `projectauth` | end-user auth for *your* app: signup/signin/verify, per-project derived signing key |
| `kv`, `storage`, `realtime`, `webhooks` | cache (Redis or in-memory), objects (filesystem or S3), WebSocket channels + presence, signed outbound webhooks |
| `notifications`, `workflows` | email/SMS/push via DB-leased queue; workflow engine (cron/webhook/event triggers) |
| `deployments`, `integrations` | deployment tracking, GitHub/GitLab dispatch, domains |
| `observability` | metrics, request logs, error groups, HTTP monitors, alert rules, resource/cost views |
| `ai`, `secrets`, `billing`, `graphql` | AI gateway/RAG/MCP, encrypted secrets, plans/invoices, GraphQL read API over console data (queries only) |

Rule: modules call each other's *services*, never repositories. Isolation: every tenant-scoped service call goes through `MembershipService.require` /
`ProjectAccess.require` (non-members get **404**, not 403); child tables use composite FKs `(organization_id, parent_id)`.

## 3. Key mechanisms
* **Tokens**: HS256 access JWT (15 min), opaque refresh tokens rotated on use with reuse detection (replay revokes the family).
* **MFA**: TOTP (RFC 6238, ±1 step, replay-protected) + 8 hashed recovery codes. Login with MFA enabled returns 401 `MFA_REQUIRED` until `totpCode` is supplied.
* **OAuth** (GitHub, Google, any OIDC incl. Keycloak): HMAC-signed `state` bound to an HttpOnly cookie, verified emails only, tokens delivered via a one-time 60 s code exchanged by POST — never in a URL.
* **Queues**: notifications, webhook deliveries and workflow runs are rows leased with `FOR UPDATE SKIP LOCKED`; at-least-once, exponential backoff, stale leases re-queued.
* **Events**: platform events (`api_key.created`, `deployment.*`, user events via `/data/v1/events`) fan out to webhooks, the realtime `events` channel and workflow EVENT triggers (loop guard: depth ≤ 3).
* **Deployments**: NEXORA does **not** run your workloads. It records deployments and triggers your CI (GitHub `workflow_dispatch`, GitLab pipeline) or a callback URL; CI reports back to `/public/deployments/{id}/callback/{token}`. Rollback = new deployment of an earlier successful version. PRODUCTION requires ADMIN.
* **AI**: providers (OpenAI-compatible, Anthropic) with encrypted keys; token accounting; RAG stores float32 embeddings in `bytea` and ranks in the application (scan limit 5000 chunks per query); MCP server at `/mcp` exposing `query_database`, `search_documents`, `send_notification`; recommendations are rule-based (no LLM).
* **Billing**: pure `lineItems()` computation from metered usage; monthly idempotent invoice job; `PaymentProvider` SPI.

## 4. Database
Flyway migrations `V1`–`V8` in `backend/src/main/resources/db/migration` (42 tables). Hibernate runs with `ddl-auto=none`; Flyway is the only schema owner.

## 5. Deviations from the original brief (deliberate, and why)
| Brief | What was built | Why / consequence |
|---|---|---|
| RabbitMQ | PostgreSQL lease queues | One fewer moving part; correct for at-least-once at this scale. Throughput ceiling is the DB. A broker could replace the leasing later |
| Temporal | Built-in workflow engine (http, delay, log, notify, db, event steps) | No external orchestrator needed; no long-running/saga semantics, no visual designer |
| Keycloak | Generic OIDC login (Keycloak works as the provider) | Not a bundled/managed Keycloak; no realm provisioning |
| pgvector | `bytea` vectors ranked in-app | Works on any PostgreSQL; O(n) per query. Swap to `vector` columns + HNSW for large corpora (the `pgvector/pgvector` image is already used) |
| OpenSearch | `databases.OpenSearchAdapter` implements it as a router-connectable engine (search/index/delete-by-query over the REST API) | Only `databases`/`router` connections use it; platform logs/errors are still searched in PostgreSQL (retention-pruned), not OpenSearch |
| Data engines | Connections and the router support PostgreSQL, pgvector, MongoDB and Redis targets; the control plane itself uses PostgreSQL only | No MySQL or other engines |
| Payment processing | `NoopPaymentProvider`: paid upgrades return 501 `PAYMENTS_NOT_CONFIGURED`, ENTERPRISE returns 422 `CONTACT_SALES` | No Stripe integration was built; implement `PaymentProvider` |
| Domains/TLS | DNS TXT ownership check (`_nexora-verify.<host>`); certificates delegated to ingress/cert-manager | NEXORA does not issue certificates |
| Rate limiting | In-memory per node | Limits are per replica when scaled out |

## 6. Known limitations
* Backups use `pg_dump` (installed in the backend image) and are only supported for PostgreSQL targets; restore requires OWNER and an explicit `confirm=true`.
* OAuth sign-in bypasses NEXORA's own MFA (the identity provider is trusted to enforce it).
* `filesystem` storage and in-memory KV are single-node; use S3 and Redis before running more than one backend replica (the Helm chart enforces this).
* Platform metrics (`/actuator/prometheus`) are closed unless `NEXORA_METRICS_TOKEN` is set.
* `NEXORA_ALLOW_PRIVATE_HOSTS=true` disables the SSRF guard for private ranges — self-hosted, trusted users only.
* Real-time WebSocket accepts the API key as a query parameter (browsers cannot set headers); it can appear in proxy logs. Use keys scoped to `realtime:subscribe` only.
* No SSO/SAML, no audit-log export, no data-residency controls, no automatic secret/key rotation.
* Never exercised against real third-party services (SMTP, Twilio, GitHub/GitLab, S3, AI providers).

## 7. Repository layout
```
backend/   Spring Boot / Flyway / tests          frontend/  React + TS + Tailwind + Vite (Vitest)
sdks/js  sdks/python  sdks/java  sdks/cli        deploy/    docker (Prometheus, Grafana), helm, k8s, terraform
docs/      this file, API.md, SDKS.md            .github/   CI
```
