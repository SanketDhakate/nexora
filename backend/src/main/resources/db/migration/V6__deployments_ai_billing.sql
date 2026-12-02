-- Deployments (extend), domains, AI infrastructure, billing history.

ALTER TABLE deployments
    ADD COLUMN rollback_of    UUID REFERENCES deployments (id) ON DELETE SET NULL,
    ADD COLUMN integration_id UUID REFERENCES integrations (id) ON DELETE SET NULL,
    ADD COLUMN callback_token_hash CHAR(64),
    ADD COLUMN log_text       TEXT NOT NULL DEFAULT '',
    ADD COLUMN ref            VARCHAR(200);

ALTER TABLE integrations ADD CONSTRAINT integrations_provider_chk CHECK (provider IN ('GITHUB', 'GITLAB'));

CREATE TABLE domains (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     UUID         NOT NULL,
    project_id          UUID         NOT NULL,
    environment_id      UUID,
    hostname            VARCHAR(253) NOT NULL,
    verification_token  VARCHAR(64)  NOT NULL,
    verified            BOOLEAN      NOT NULL DEFAULT FALSE,
    ssl_status          VARCHAR(30)  NOT NULL DEFAULT 'PENDING_VERIFICATION',
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, environment_id) REFERENCES environments (organization_id, id) ON DELETE SET NULL (environment_id)
);
CREATE UNIQUE INDEX domains_hostname_uq ON domains (lower(hostname));

CREATE TABLE ai_providers (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    name             VARCHAR(120) NOT NULL,
    kind             VARCHAR(24)  NOT NULL,
    base_url         VARCHAR(300) NOT NULL,
    api_key_enc      BYTEA,
    chat_model       VARCHAR(120),
    embedding_model  VARCHAR(120),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT ai_providers_kind_chk CHECK (kind IN ('OPENAI_COMPATIBLE', 'ANTHROPIC'))
);
CREATE UNIQUE INDEX ai_providers_name_uq ON ai_providers (project_id, name);

CREATE TABLE ai_usage (
    id                 BIGSERIAL PRIMARY KEY,
    organization_id    UUID        NOT NULL,
    project_id         UUID        NOT NULL,
    provider_id        UUID        REFERENCES ai_providers (id) ON DELETE SET NULL,
    kind               VARCHAR(12) NOT NULL,
    model              VARCHAR(120),
    prompt_tokens      INT         NOT NULL DEFAULT 0,
    completion_tokens  INT         NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX ai_usage_project_idx ON ai_usage (project_id, created_at DESC);

-- Embeddings are stored as packed float32 and ranked in the application (bounded scan).
-- The compose image already ships pgvector; swapping this column to vector(n) + HNSW is a pure storage change.
CREATE TABLE ai_documents (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL,
    project_id       UUID         NOT NULL,
    collection       VARCHAR(80)  NOT NULL DEFAULT 'default',
    content          TEXT         NOT NULL,
    embedding        BYTEA        NOT NULL,
    metadata         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, project_id) REFERENCES projects (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX ai_documents_project_idx ON ai_documents (project_id, collection);

CREATE TABLE billing_history (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    period_start     TIMESTAMPTZ  NOT NULL,
    period_end       TIMESTAMPTZ  NOT NULL,
    plan             VARCHAR(30)  NOT NULL,
    amount_cents     BIGINT       NOT NULL,
    line_items       JSONB        NOT NULL DEFAULT '[]'::jsonb,
    status           VARCHAR(12)  NOT NULL DEFAULT 'OPEN',
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT billing_status_chk CHECK (status IN ('OPEN', 'PAID', 'VOID'))
);
CREATE UNIQUE INDEX billing_history_period_uq ON billing_history (organization_id, period_start);
