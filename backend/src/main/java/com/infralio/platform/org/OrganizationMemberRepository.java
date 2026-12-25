package com.infralio.platform.org;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OrganizationMemberRepository extends JpaRepository<OrganizationMember, OrganizationMemberId> {
    @Query("select m from OrganizationMember m where m.id.userId = :userId")
    List<OrganizationMember> findByUser(UUID userId);

    @Query("select count(m) from OrganizationMember m where m.id.organizationId = :orgId and m.role = com.infralio.platform.org.Role.OWNER")
    long countOwners(UUID orgId);
}
