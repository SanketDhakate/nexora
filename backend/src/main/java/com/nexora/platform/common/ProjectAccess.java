package com.nexora.platform.common;

import com.nexora.platform.org.MembershipService;
import com.nexora.platform.org.Role;
import com.nexora.platform.project.Project;
import com.nexora.platform.project.ProjectService;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Authorization for project-scoped console endpoints: org membership with a minimum role + project must belong to the org. */
@Service
public class ProjectAccess {
    private final MembershipService membership;
    private final ProjectService projects;

    public ProjectAccess(MembershipService membership, ProjectService projects) {
        this.membership = membership;
        this.projects = projects;
    }

    public Project require(UUID orgId, UUID projectId, UUID userId, Role min) {
        membership.require(orgId, userId, min);
        return projects.find(orgId, projectId);
    }
}
