package com.infralio.platform.apikey;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "api_keys")
public class ApiKey {
    @Id private UUID id;
    @Column(name = "organization_id", nullable = false, updatable = false) private UUID organizationId;
    @Column(name = "project_id", nullable = false, updatable = false) private UUID projectId;
    @Column(nullable = false) private String name;
    @Column(name = "key_prefix", nullable = false) private String keyPrefix;
    @Column(name = "key_hash", nullable = false) private String keyHash;
    @JdbcTypeCode(SqlTypes.ARRAY) @Column(nullable = false, columnDefinition = "varchar(40)[]") private String[] scopes;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
    @Column(name = "expires_at") private Instant expiresAt;
    @Column(name = "last_used_at") private Instant lastUsedAt;
    @Column(name = "revoked_at") private Instant revokedAt;

    protected ApiKey() {}
    public ApiKey(UUID orgId, UUID projectId, String name, String prefix, String hash, String[] scopes, UUID createdBy, Instant expiresAt) {
        this.id = UUID.randomUUID();
        this.organizationId = orgId;
        this.projectId = projectId;
        this.name = name;
        this.keyPrefix = prefix;
        this.keyHash = hash;
        this.scopes = scopes;
        this.createdBy = createdBy;
        this.expiresAt = expiresAt;
    }

    public UUID getId() { return id; }
    public UUID getProjectId() { return projectId; }
    public String getName() { return name; }
    public String getKeyPrefix() { return keyPrefix; }
    public String[] getScopes() { return scopes; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public void revoke() { if (revokedAt == null) revokedAt = Instant.now(); }
}
