-- Data plane: gateway, router, storage, webhooks, project users, secrets.

ALTER TABLE database_connections ADD CONSTRAINT db_conn_org_id_uq UNIQUE (organization_id, id);

CREATE TABLE project_users (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    email            VARCHAR(254) NOT NULL,
    password_hash    VARCHAR(100) NOT NULL,
    display_name     VARCHAR(120),
    failed_logins    INT          NOT NULL DEFAULT 0,
    locked_until     TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT project_users_email_chk CHECK (email = lower(email))
);
CREATE UNIQUE INDEX project_users_email_uq ON project_users (project_id, email);

CREATE TABLE project_secrets (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    name             VARCHAR(120) NOT NULL,
    value_enc        BYTEA        NOT NULL,
    created_by       UUID         NOT NULL REFERENCES users (id),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT project_secrets_name_chk CHECK (name ~ '^[A-Z][A-Z0-9_]{0,99}$')
);
CREATE UNIQUE INDEX project_secrets_name_uq ON project_secrets (project_id, name);

CREATE TABLE routing_rules (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id         UUID         NOT NULL,
    project_id              UUID         NOT NULL,
    name                    VARCHAR(120) NOT NULL,
    priority                INT          NOT NULL DEFAULT 100,
    operation               VARCHAR(10)  NOT NULL DEFAULT 'ANY',
    target_pattern          VARCHAR(200) NOT NULL DEFAULT '*',
    primary_connection_id   UUID         NOT NULL,
    fallback_connection_id  UUID,
    cache_ttl_seconds       INT          NOT NULL DEFAULT 0,
    timeout_ms              INT          NOT NULL DEFAULT 5000,
    enabled                 BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, primary_connection_id) REFERENCES database_connections (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, fallback_connection_id) REFERENCES database_connections (organization_id, id) ON DELETE SET NULL (fallback_connection_id),
    CONSTRAINT routing_rules_op_chk CHECK (operation IN ('READ', 'WRITE', 'ANY')),
    CONSTRAINT routing_rules_ttl_chk CHECK (cache_ttl_seconds BETWEEN 0 AND 86400),
    CONSTRAINT routing_rules_timeout_chk CHECK (timeout_ms BETWEEN 100 AND 60000)
);
CREATE INDEX routing_rules_project_idx ON routing_rules (project_id, priority);

CREATE TABLE api_request_logs (
    id               BIGSERIAL PRIMARY KEY,
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    api_key_id       UUID,
    method           VARCHAR(10)  NOT NULL,
    path             VARCHAR(300) NOT NULL,
    status           INT          NOT NULL,
    latency_ms       INT          NOT NULL,
    ip_address       VARCHAR(45),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX api_request_logs_project_idx ON api_request_logs (project_id, created_at DESC);
CREATE INDEX api_request_logs_org_idx ON api_request_logs (organization_id, created_at DESC);

CREATE TABLE storage_objects (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID          NOT NULL,
    project_id       UUID          NOT NULL,
    object_key       VARCHAR(512)  NOT NULL,
    size_bytes       BIGINT        NOT NULL,
    content_type     VARCHAR(150),
    sha256           CHAR(64)      NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT storage_size_chk CHECK (size_bytes >= 0)
);
CREATE UNIQUE INDEX storage_objects_key_uq ON storage_objects (project_id, object_key);

CREATE TABLE webhook_endpoints (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    url              VARCHAR(500) NOT NULL,
    secret_enc       BYTEA        NOT NULL,
    events           JSONB        NOT NULL DEFAULT '["*"]'::jsonb,
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX webhook_endpoints_project_idx ON webhook_endpoints (project_id);

CREATE TABLE webhook_deliveries (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    endpoint_id      UUID         NOT NULL REFERENCES webhook_endpoints (id) ON DELETE CASCADE,
    event_type       VARCHAR(80)  NOT NULL,
    payload          JSONB        NOT NULL,
    status           VARCHAR(12)  NOT NULL DEFAULT 'PENDING',
    attempts         INT          NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_status_code INT,
    last_error       VARCHAR(500),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT webhook_deliveries_status_chk CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED'))
);
CREATE INDEX webhook_deliveries_due_idx ON webhook_deliveries (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX webhook_deliveries_endpoint_idx ON webhook_deliveries (endpoint_id, created_at DESC);

CREATE TABLE backup_jobs (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    connection_id    UUID         NOT NULL,
    status           VARCHAR(12)  NOT NULL DEFAULT 'RUNNING',
    location         VARCHAR(500),
    size_bytes       BIGINT,
    error            VARCHAR(500),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at      TIMESTAMPTZ,
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, connection_id) REFERENCES database_connections (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT backup_jobs_status_chk CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED'))
);
CREATE INDEX backup_jobs_project_idx ON backup_jobs (project_id, created_at DESC);

CREATE TABLE oauth_identities (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    provider          VARCHAR(30)  NOT NULL,
    provider_user_id  VARCHAR(120) NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX oauth_identities_uq ON oauth_identities (provider, provider_user_id);
