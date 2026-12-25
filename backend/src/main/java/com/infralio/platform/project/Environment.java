package com.infralio.platform.project;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "environments")
public class Environment {
    @Id private UUID id;
    @Column(name = "organization_id", nullable = false, updatable = false) private UUID organizationId;
    @Column(name = "project_id", nullable = false, updatable = false) private UUID projectId;
    @Column(nullable = false) private String name;
    @Column(nullable = false) private String kind;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();

    protected Environment() {}
    public Environment(UUID organizationId, UUID projectId, String name, String kind) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.projectId = projectId;
        this.name = name;
        this.kind = kind;
    }

    public UUID getId() { return id; }
    public UUID getProjectId() { return projectId; }
    public String getName() { return name; }
    public String getKind() { return kind; }
}
