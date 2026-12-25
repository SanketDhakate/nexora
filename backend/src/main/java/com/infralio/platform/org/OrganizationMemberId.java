package com.infralio.platform.org;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class OrganizationMemberId implements Serializable {
    @Column(name = "organization_id") private UUID organizationId;
    @Column(name = "user_id") private UUID userId;

    protected OrganizationMemberId() {}
    public OrganizationMemberId(UUID organizationId, UUID userId) {
        this.organizationId = organizationId;
        this.userId = userId;
    }

    public UUID getOrganizationId() { return organizationId; }
    public UUID getUserId() { return userId; }

    @Override public boolean equals(Object o) {
        return o instanceof OrganizationMemberId i && Objects.equals(organizationId, i.organizationId) && Objects.equals(userId, i.userId);
    }
    @Override public int hashCode() { return Objects.hash(organizationId, userId); }
}
