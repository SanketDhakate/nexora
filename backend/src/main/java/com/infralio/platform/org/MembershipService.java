package com.infralio.platform.org;

import com.infralio.platform.common.ApiException;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Single choke point for tenant authorization. Every tenant-scoped service call goes through
 * {@link #require}; non-members get 404 (not 403) so organization existence is not disclosed.
 */
@Service
public class MembershipService {
    private final OrganizationMemberRepository members;

    public MembershipService(OrganizationMemberRepository members) { this.members = members; }

    public Role require(UUID orgId, UUID userId, Role minimum) {
        OrganizationMember m = members.findById(new OrganizationMemberId(orgId, userId))
                .orElseThrow(() -> ApiException.notFound("Organization"));
        if (!m.getRole().atLeast(minimum)) throw ApiException.forbidden();
        return m.getRole();
    }
}
