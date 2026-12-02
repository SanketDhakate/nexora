-- Projects, environments, services and database connections.
-- Child tables repeat organization_id and use composite foreign keys so a row can
-- never reference a parent belonging to a different tenant.

CREATE TABLE projects (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    name             VARCHAR(120) NOT NULL,
    slug             VARCHAR(63)  NOT NULL,
    description      VARCHAR(500),
    region           VARCHAR(40)  NOT NULL DEFAULT 'local',
    created_by       UUID         NOT NULL REFERENCES users (id),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    archived_at      TIMESTAMPTZ,
    CONSTRAINT projects_slug_chk CHECK (slug ~ '^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$'),
    CONSTRAINT projects_org_id_uq UNIQUE (organization_id, id)
);
CREATE UNIQUE INDEX projects_org_slug_uq ON projects (organization_id, slug);

CREATE TABLE environments (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    name             VARCHAR(60)  NOT NULL,
    kind             VARCHAR(20)  NOT NULL DEFAULT 'DEVELOPMENT',
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT environments_kind_chk CHECK (kind IN ('DEVELOPMENT', 'STAGING', 'PRODUCTION')),
    CONSTRAINT environments_org_id_uq UNIQUE (organization_id, id)
);
CREATE UNIQUE INDEX environments_project_name_uq ON environments (project_id, name);

CREATE TABLE services (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID        NOT NULL,
    environment_id   UUID        NOT NULL,
    type             VARCHAR(40) NOT NULL,      -- DATABASE, CACHE, STORAGE, AUTH, ...
    name             VARCHAR(120) NOT NULL,
    status           VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    config           JSONB       NOT NULL DEFAULT '{}'::jsonb,   -- never holds secrets
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, environment_id) REFERENCES environments (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT services_status_chk CHECK (status IN ('PENDING', 'RUNNING', 'STOPPED', 'FAILED')),
    CONSTRAINT services_org_id_uq UNIQUE (organization_id, id)
);
CREATE INDEX services_env_idx ON services (environment_id);

CREATE TABLE service_instances (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID        NOT NULL,
    service_id       UUID        NOT NULL,
    host             VARCHAR(255),
    port             INT,
    status           VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    last_heartbeat   TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, service_id) REFERENCES services (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT service_instances_port_chk CHECK (port IS NULL OR port BETWEEN 1 AND 65535)
);
CREATE INDEX service_instances_service_idx ON service_instances (service_id);

CREATE TABLE database_connections (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id   UUID         NOT NULL,
    project_id        UUID         NOT NULL,
    environment_id    UUID,
    name              VARCHAR(120) NOT NULL,
    engine            VARCHAR(20)  NOT NULL,
    host              VARCHAR(255) NOT NULL,
    port              INT          NOT NULL,
    database_name     VARCHAR(120),
    credentials_enc   BYTEA        NOT NULL,   -- AES-256-GCM(nonce||ciphertext); never plaintext
    ssl_mode          VARCHAR(20)  NOT NULL DEFAULT 'require',
    status            VARCHAR(20)  NOT NULL DEFAULT 'UNKNOWN',
    last_checked_at   TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, environment_id) REFERENCES environments (organization_id, id) ON DELETE SET NULL (environment_id),
    CONSTRAINT db_conn_engine_chk CHECK (engine IN ('POSTGRESQL', 'MONGODB', 'REDIS', 'PGVECTOR', 'OPENSEARCH')),
    CONSTRAINT db_conn_port_chk CHECK (port BETWEEN 1 AND 65535)
);
CREATE UNIQUE INDEX db_conn_project_name_uq ON database_connections (project_id, name);

CREATE TABLE api_keys (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    name             VARCHAR(120) NOT NULL,
    key_prefix       VARCHAR(16)  NOT NULL,       -- shown in UI, e.g. nxk_live_ab12cd
    key_hash         CHAR(64)     NOT NULL,       -- SHA-256 hex of full key; full key shown once
    scopes           VARCHAR(40)[] NOT NULL DEFAULT '{}',
    created_by       UUID         NOT NULL REFERENCES users (id),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at       TIMESTAMPTZ,
    last_used_at     TIMESTAMPTZ,
    revoked_at       TIMESTAMPTZ,
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX api_keys_hash_uq ON api_keys (key_hash);
CREATE INDEX api_keys_project_idx ON api_keys (project_id);
