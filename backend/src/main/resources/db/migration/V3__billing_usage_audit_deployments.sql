-- Billing, usage, audit, deployments, integrations, notification templates.

CREATE TABLE subscriptions (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id        UUID        NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    plan                   VARCHAR(30) NOT NULL DEFAULT 'FREE',
    status                 VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    current_period_start   TIMESTAMPTZ NOT NULL DEFAULT now(),
    current_period_end     TIMESTAMPTZ,
    quota_projects         INT         NOT NULL DEFAULT 3,
    quota_api_requests     BIGINT      NOT NULL DEFAULT 100000,
    quota_storage_bytes    BIGINT      NOT NULL DEFAULT 1073741824,
    external_ref           VARCHAR(120),
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT subscriptions_plan_chk CHECK (plan IN ('FREE', 'PRO', 'ENTERPRISE', 'SELF_HOSTED')),
    CONSTRAINT subscriptions_status_chk CHECK (status IN ('ACTIVE', 'PAST_DUE', 'CANCELED'))
);
CREATE UNIQUE INDEX subscriptions_org_active_uq ON subscriptions (organization_id) WHERE status = 'ACTIVE';

CREATE TABLE usage_records (
    id               BIGSERIAL PRIMARY KEY,
    organization_id  UUID         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    project_id       UUID,
    metric           VARCHAR(40)  NOT NULL,   -- api_requests, storage_bytes, cache_hits, cache_misses, ...
    quantity         BIGINT       NOT NULL,
    period_start     TIMESTAMPTZ  NOT NULL,
    recorded_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT usage_quantity_chk CHECK (quantity >= 0)
);
CREATE INDEX usage_org_metric_idx ON usage_records (organization_id, metric, period_start DESC);

CREATE TABLE audit_logs (
    id               BIGSERIAL PRIMARY KEY,
    organization_id  UUID,                    -- NULL for pre-tenant events (e.g. failed login)
    actor_user_id    UUID,
    actor_api_key_id UUID,
    action           VARCHAR(80)  NOT NULL,
    target_type      VARCHAR(40),
    target_id        VARCHAR(64),
    ip_address       VARCHAR(45),
    metadata         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX audit_org_time_idx ON audit_logs (organization_id, created_at DESC);
CREATE INDEX audit_actor_idx ON audit_logs (actor_user_id);

-- Audit rows are append-only.
CREATE FUNCTION audit_logs_immutable() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_logs is append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER audit_logs_no_update BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION audit_logs_immutable();

CREATE TABLE deployments (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    environment_id   UUID,
    version          VARCHAR(80)  NOT NULL,
    commit_sha       VARCHAR(64),
    status           VARCHAR(20)  NOT NULL DEFAULT 'QUEUED',
    triggered_by     UUID REFERENCES users (id),
    started_at       TIMESTAMPTZ,
    finished_at      TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, environment_id) REFERENCES environments (organization_id, id) ON DELETE SET NULL (environment_id),
    CONSTRAINT deployments_status_chk CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'ROLLED_BACK'))
);
CREATE INDEX deployments_project_idx ON deployments (project_id, created_at DESC);

CREATE TABLE integrations (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    provider         VARCHAR(40)  NOT NULL,   -- GITHUB, GITLAB, SLACK, ...
    display_name     VARCHAR(120) NOT NULL,
    config           JSONB        NOT NULL DEFAULT '{}'::jsonb,
    secret_enc       BYTEA,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX integrations_org_idx ON integrations (organization_id);

CREATE TABLE notification_templates (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    name             VARCHAR(120) NOT NULL,
    channel          VARCHAR(20)  NOT NULL,
    subject          VARCHAR(300),
    body             TEXT         NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT notif_channel_chk CHECK (channel IN ('EMAIL', 'SMS', 'PUSH'))
);
CREATE UNIQUE INDEX notif_templates_org_name_uq ON notification_templates (organization_id, name);
