package com.infralio.platform.org;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "organization_members")
public class OrganizationMember {
    @EmbeddedId private OrganizationMemberId id;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Role role;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();

    protected OrganizationMember() {}
    public OrganizationMember(UUID orgId, UUID userId, Role role) {
        this.id = new OrganizationMemberId(orgId, userId);
        this.role = role;
    }

    public OrganizationMemberId getId() { return id; }
    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role; }
}
