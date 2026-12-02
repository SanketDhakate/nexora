-- Notifications delivery, workflows, observability.

CREATE TABLE notification_deliveries (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    project_id       UUID,
    channel          VARCHAR(20)  NOT NULL,
    recipient        VARCHAR(300) NOT NULL,
    subject          VARCHAR(300),
    body             TEXT         NOT NULL,
    status           VARCHAR(12)  NOT NULL DEFAULT 'QUEUED',
    attempts         INT          NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_error       VARCHAR(500),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at          TIMESTAMPTZ,
    CONSTRAINT notif_del_channel_chk CHECK (channel IN ('EMAIL', 'SMS', 'PUSH')),
    CONSTRAINT notif_del_status_chk CHECK (status IN ('QUEUED', 'SENT', 'FAILED'))
);
CREATE INDEX notif_del_due_idx ON notification_deliveries (next_attempt_at) WHERE status = 'QUEUED';
CREATE INDEX notif_del_org_idx ON notification_deliveries (organization_id, created_at DESC);

CREATE TABLE workflows (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id        UUID         NOT NULL,
    project_id             UUID         NOT NULL,
    name                   VARCHAR(120) NOT NULL,
    definition             JSONB        NOT NULL DEFAULT '{"steps":[]}'::jsonb,
    trigger_type           VARCHAR(12)  NOT NULL DEFAULT 'MANUAL',
    cron                   VARCHAR(100),
    event_name             VARCHAR(80),
    webhook_token_hash     CHAR(64),
    retry_max              INT          NOT NULL DEFAULT 0,
    retry_backoff_seconds  INT          NOT NULL DEFAULT 30,
    enabled                BOOLEAN      NOT NULL DEFAULT TRUE,
    next_run_at            TIMESTAMPTZ,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT workflows_trigger_chk CHECK (trigger_type IN ('MANUAL', 'SCHEDULE', 'WEBHOOK', 'EVENT')),
    CONSTRAINT workflows_retry_chk CHECK (retry_max BETWEEN 0 AND 10 AND retry_backoff_seconds BETWEEN 1 AND 86400)
);
CREATE INDEX workflows_project_idx ON workflows (project_id);
CREATE INDEX workflows_due_idx ON workflows (next_run_at) WHERE trigger_type = 'SCHEDULE' AND enabled;
CREATE UNIQUE INDEX workflows_org_id_uq ON workflows (organization_id, id);

CREATE TABLE workflow_executions (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    workflow_id      UUID         NOT NULL,
    status           VARCHAR(12)  NOT NULL DEFAULT 'QUEUED',
    attempt          INT          NOT NULL DEFAULT 1,
    trigger_source   VARCHAR(20)  NOT NULL,
    trigger_payload  JSONB        NOT NULL DEFAULT '{}'::jsonb,
    run_after        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    started_at       TIMESTAMPTZ,
    finished_at      TIMESTAMPTZ,
    error            VARCHAR(1000),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, workflow_id) REFERENCES workflows (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT wf_exec_status_chk CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED'))
);
CREATE INDEX wf_exec_due_idx ON workflow_executions (run_after) WHERE status = 'QUEUED';
CREATE INDEX wf_exec_workflow_idx ON workflow_executions (workflow_id, created_at DESC);

CREATE TABLE workflow_step_logs (
    id            BIGSERIAL PRIMARY KEY,
    execution_id  UUID         NOT NULL REFERENCES workflow_executions (id) ON DELETE CASCADE,
    step_index    INT          NOT NULL,
    step_type     VARCHAR(20)  NOT NULL,
    status        VARCHAR(12)  NOT NULL,
    output        TEXT,
    duration_ms   INT          NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX wf_step_logs_exec_idx ON workflow_step_logs (execution_id, step_index);

CREATE TABLE monitors (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id   UUID         NOT NULL,
    project_id        UUID         NOT NULL,
    name              VARCHAR(120) NOT NULL,
    url               VARCHAR(500) NOT NULL,
    interval_seconds  INT          NOT NULL DEFAULT 60,
    expected_status   INT          NOT NULL DEFAULT 200,
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    last_ok           BOOLEAN,
    last_checked_at   TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT monitors_interval_chk CHECK (interval_seconds BETWEEN 30 AND 86400)
);
CREATE INDEX monitors_project_idx ON monitors (project_id);

CREATE TABLE monitor_checks (
    id               BIGSERIAL PRIMARY KEY,
    monitor_id       UUID        NOT NULL REFERENCES monitors (id) ON DELETE CASCADE,
    ok               BOOLEAN     NOT NULL,
    status_code      INT,
    latency_ms       INT,
    error            VARCHAR(300),
    checked_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX monitor_checks_idx ON monitor_checks (monitor_id, checked_at DESC);

CREATE TABLE error_events (
    id               BIGSERIAL PRIMARY KEY,
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    fingerprint      CHAR(64)     NOT NULL,
    message          VARCHAR(1000) NOT NULL,
    stack            TEXT,
    level            VARCHAR(10)  NOT NULL DEFAULT 'ERROR',
    context          JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX error_events_project_idx ON error_events (project_id, created_at DESC);
CREATE INDEX error_events_fp_idx ON error_events (project_id, fingerprint);

CREATE TABLE alert_rules (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id   UUID         NOT NULL,
    project_id        UUID         NOT NULL,
    name              VARCHAR(120) NOT NULL,
    metric            VARCHAR(20)  NOT NULL,
    threshold         DOUBLE PRECISION NOT NULL,
    window_minutes    INT          NOT NULL DEFAULT 5,
    notify_email      VARCHAR(254),
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    last_triggered_at TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT alert_rules_metric_chk CHECK (metric IN ('ERROR_RATE', 'LATENCY_P95', 'UPTIME', 'ERROR_COUNT')),
    CONSTRAINT alert_rules_window_chk CHECK (window_minutes BETWEEN 1 AND 1440)
);
CREATE INDEX alert_rules_project_idx ON alert_rules (project_id);

CREATE TABLE alert_events (
    id               BIGSERIAL PRIMARY KEY,
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    rule_id          UUID         NOT NULL REFERENCES alert_rules (id) ON DELETE CASCADE,
    message          VARCHAR(500) NOT NULL,
    value            DOUBLE PRECISION,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX alert_events_project_idx ON alert_events (project_id, created_at DESC);
