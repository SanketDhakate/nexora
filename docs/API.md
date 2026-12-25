# Infralio API reference

Interactive OpenAPI: `/swagger-ui.html` (JSON at `/v3/api-docs`). GraphQL read API: `/graphql` (JWT, queries only; schema in `backend/src/main/resources/graphql/schema.graphqls`).
All console routes are under `/api/v1` and need `Authorization: Bearer <access token>` unless marked public. Cross-tenant access returns **404**.
Route list below was generated from the controllers; request/response schemas are in Swagger.

## Errors
`application/problem+json`: `{type,title,status,detail,code,errors?}` where `errors` is a field→message map for validation failures.
Common codes: `VALIDATION_FAILED` 400 · `UNAUTHORIZED` 401 (login with MFA enabled and no code: detail `MFA_REQUIRED`) · `FORBIDDEN` 403 · `INSUFFICIENT_SCOPE` 403 (API key lacks scope) · `NOT_FOUND` 404 ·
`CONFLICT`-family 409 (`EMAIL_TAKEN`, `SLUG_TAKEN`, `NAME_TAKEN`, `DOMAIN_TAKEN`, `ALREADY_MEMBER`, `LAST_OWNER`, `PROVIDER_EXISTS`) · `ACCOUNT_LOCKED` 429 · `RATE_LIMITED` 429 (honours `Retry-After`) ·
`QUOTA_EXCEEDED` 402 · `PAYMENTS_NOT_CONFIGURED` 501 · `CONTACT_SALES` 422 · plus specific 4xx codes such as `HOST_NOT_ALLOWED` (SSRF guard), `INVALID_CRON`, `INVALID_DEFINITION`, `RESERVED_EVENT`, `CONFIRMATION_REQUIRED`, `BACKUP_UNSUPPORTED`, `NO_PROVIDER`, `PROVIDER_ERROR`.

## Data plane (API key; `Authorization: Bearer nxk_…` or `X-API-Key`)
| Route | Scope |
|---|---|
| POST `/data/v1/db/query` | `database:read` (SELECT/RAW_READ) · `database:write` (INSERT/UPDATE/DELETE/RAW_WRITE/COMMAND) |
| GET/PUT/DELETE `/data/v1/cache/{key}` | `cache:read` / `cache:write` |
| POST/GET `/data/v1/storage/objects` · GET/DELETE `/data/v1/storage/object` · POST `/data/v1/storage/signed-url` | `storage:read` / `storage:write` |
| POST `/data/v1/realtime/publish` · WebSocket `/ws` | `realtime:publish` / `realtime:subscribe` |
| POST `/data/v1/notifications/send` | `notifications:send` |
| POST `/data/v1/workflows/{id}/run` | `workflows:trigger` |
| POST `/data/v1/events` | `events:publish` |
| POST `/data/v1/errors` | `errors:write` |
| GET `/data/v1/secrets/{name}` | `secrets:read` |
| POST `/data/v1/auth/signup|signin|verify` | `auth:users` |
| POST `/data/v1/ai/chat|embeddings|documents|documents/query` | `ai:invoke` |
| POST `/mcp` (JSON-RPC 2.0) | per tool: `query_database`→`database:read`, `search_documents`→`ai:invoke`, `send_notification`→`notifications:send` |
Also defined: `auth:admin`. Public: GET `/public/storage/{projectId}` (signed), POST `/public/hooks/workflows/{id}/{token}`, POST `/public/deployments/{id}/callback/{token}`.

## Console routes

**ai**
```
GET    /orgs/{orgId}/projects/{projectId}/ai/providers
POST   /orgs/{orgId}/projects/{projectId}/ai/providers
DELETE /orgs/{orgId}/projects/{projectId}/ai/providers/{id}
GET    /orgs/{orgId}/projects/{projectId}/ai/usage
GET    /orgs/{orgId}/projects/{projectId}/ai/collections
DELETE /orgs/{orgId}/projects/{projectId}/ai/collections/{name}
POST   /orgs/{orgId}/projects/{projectId}/ai/chat
GET    /orgs/{orgId}/projects/{projectId}/ai/recommendations
```

**apikey**
```
POST   /orgs/{orgId}/projects/{projectId}/api-keys
GET    /orgs/{orgId}/projects/{projectId}/api-keys
DELETE /orgs/{orgId}/projects/{projectId}/api-keys/{keyId}
```

**billing**
```
GET    /billing/plans
GET    /orgs/{orgId}/billing
PUT    /orgs/{orgId}/billing/plan
GET    /orgs/{orgId}/billing/invoices
```

**databases**
```
POST   /orgs/{orgId}/projects/{projectId}/databases
GET    /orgs/{orgId}/projects/{projectId}/databases
DELETE /orgs/{orgId}/projects/{projectId}/databases/{id}
POST   /orgs/{orgId}/projects/{projectId}/databases/{id}/test
GET    /orgs/{orgId}/projects/{projectId}/databases/{id}/schema
GET    /orgs/{orgId}/projects/{projectId}/databases/{id}/stats
POST   /orgs/{orgId}/projects/{projectId}/databases/{id}/query
GET    /orgs/{orgId}/projects/{projectId}/databases/{id}/migrations
POST   /orgs/{orgId}/projects/{projectId}/databases/{id}/migrations
GET    /orgs/{orgId}/projects/{projectId}/backups
POST   /orgs/{orgId}/projects/{projectId}/databases/{id}/backups
POST   /orgs/{orgId}/projects/{projectId}/backups/{jobId}/restore
```

**deployments**
```
GET    /orgs/{orgId}/projects/{projectId}/environments
GET    /orgs/{orgId}/projects/{projectId}/deployments
GET    /orgs/{orgId}/projects/{projectId}/deployments/{id}
POST   /orgs/{orgId}/projects/{projectId}/deployments
POST   /orgs/{orgId}/projects/{projectId}/deployments/{id}/rollback
GET    /orgs/{orgId}/projects/{projectId}/domains
POST   /orgs/{orgId}/projects/{projectId}/domains
POST   /orgs/{orgId}/projects/{projectId}/domains/{id}/verify
DELETE /orgs/{orgId}/projects/{projectId}/domains/{id}
```

**identity**
```
GET    /account/security
POST   /account/mfa/setup
POST   /account/mfa/enable
POST   /account/mfa/disable
GET    /account/sessions
DELETE /account/sessions/{familyId}
```

**identity**
```
POST   /auth/register
POST   /auth/login
POST   /auth/refresh
POST   /auth/logout
POST   /auth/password-reset/request
POST   /auth/password-reset/confirm
GET    /me
```

**identity**
```
GET    /auth/oauth/providers
GET    /auth/oauth/{name}/start
GET    /auth/oauth/{name}/callback
POST   /auth/oauth/exchange
```

**integrations**
```
GET    /orgs/{orgId}/integrations
POST   /orgs/{orgId}/integrations
DELETE /orgs/{orgId}/integrations/{id}
POST   /orgs/{orgId}/integrations/{id}/test
GET    /orgs/{orgId}/integrations/{id}/repos
```

**notifications**
```
GET    /orgs/{orgId}/notifications/templates
POST   /orgs/{orgId}/notifications/templates
DELETE /orgs/{orgId}/notifications/templates/{id}
GET    /orgs/{orgId}/notifications/deliveries
POST   /orgs/{orgId}/projects/{projectId}/notifications/send
```

**observability**
```
GET    /orgs/{orgId}/projects/{projectId}/observability/metrics
GET    /orgs/{orgId}/projects/{projectId}/observability/logs
GET    /orgs/{orgId}/projects/{projectId}/observability/errors
GET    /orgs/{orgId}/resources
GET    /orgs/{orgId}/cost
GET    /orgs/{orgId}/projects/{projectId}/monitors
POST   /orgs/{orgId}/projects/{projectId}/monitors
DELETE /orgs/{orgId}/projects/{projectId}/monitors/{id}
GET    /orgs/{orgId}/projects/{projectId}/monitors/{id}/checks
GET    /orgs/{orgId}/projects/{projectId}/alerts
POST   /orgs/{orgId}/projects/{projectId}/alerts
DELETE /orgs/{orgId}/projects/{projectId}/alerts/{id}
GET    /orgs/{orgId}/projects/{projectId}/alert-events
```

**org**
```
POST   /orgs
GET    /orgs
GET    /orgs/{orgId}
GET    /orgs/{orgId}/members
POST   /orgs/{orgId}/members
PATCH  /orgs/{orgId}/members/{userId}
DELETE /orgs/{orgId}/members/{userId}
GET    /orgs/{orgId}/audit-logs
```

**overview**
```
GET    /orgs/{orgId}/overview
```

**project**
```
POST   /orgs/{orgId}/projects
GET    /orgs/{orgId}/projects
GET    /orgs/{orgId}/projects/{projectId}
PUT    /orgs/{orgId}/projects/{projectId}
DELETE /orgs/{orgId}/projects/{projectId}
```

**realtime**
```
GET    /orgs/{orgId}/projects/{projectId}/realtime/presence
```

**router**
```
GET    /orgs/{orgId}/projects/{projectId}/router/rules
POST   /orgs/{orgId}/projects/{projectId}/router/rules
PUT    /orgs/{orgId}/projects/{projectId}/router/rules/{ruleId}
DELETE /orgs/{orgId}/projects/{projectId}/router/rules/{ruleId}
POST   /orgs/{orgId}/projects/{projectId}/router/execute
```

**storage**
```
GET    /orgs/{orgId}/projects/{projectId}/storage/objects
POST   /orgs/{orgId}/projects/{projectId}/storage/objects
GET    /orgs/{orgId}/projects/{projectId}/storage/object
DELETE /orgs/{orgId}/projects/{projectId}/storage/object
POST   /orgs/{orgId}/projects/{projectId}/storage/signed-url
```

**webhooks**
```
GET    /orgs/{orgId}/projects/{projectId}/webhooks
POST   /orgs/{orgId}/projects/{projectId}/webhooks
DELETE /orgs/{orgId}/projects/{projectId}/webhooks/{id}
GET    /orgs/{orgId}/projects/{projectId}/webhooks/{id}/deliveries
POST   /orgs/{orgId}/projects/{projectId}/webhooks/{id}/test
```
