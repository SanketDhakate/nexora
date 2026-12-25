package com.infralio.platform.project;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.ApiException;
import com.infralio.platform.common.Slugs;
import com.infralio.platform.org.MembershipService;
import com.infralio.platform.org.Role;
import com.infralio.platform.project.ProjectDtos.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {
    private final ProjectRepository projects;
    private final EnvironmentRepository environments;
    private final MembershipService membership;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public ProjectService(ProjectRepository projects, EnvironmentRepository environments, MembershipService membership,
                          AuditService audit, JdbcTemplate jdbc) {
        this.projects = projects;
        this.environments = environments;
        this.membership = membership;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Transactional
    public ProjectView create(UUID orgId, UUID userId, CreateProjectRequest req) {
        membership.require(orgId, userId, Role.DEVELOPER);
        Integer quota = jdbc.query("SELECT quota_projects FROM subscriptions WHERE organization_id = ? AND status = 'ACTIVE'",
                rs -> rs.next() ? rs.getInt(1) : null, orgId);
        if (quota != null && projects.countByOrganizationId(orgId) >= quota)
            throw new ApiException(org.springframework.http.HttpStatus.PAYMENT_REQUIRED, "QUOTA_EXCEEDED",
                    "Project quota reached for the current plan (" + quota + ")");
        String slug = req.slug() != null && !req.slug().isBlank() ? req.slug() : Slugs.from(req.name());
        if (!Slugs.isValid(slug)) throw ApiException.badRequest("INVALID_SLUG", "Could not derive a valid slug; provide one explicitly");
        if (projects.existsByOrganizationIdAndSlug(orgId, slug)) throw ApiException.conflict("SLUG_TAKEN", "Project slug is already in use");
        Project p = projects.saveAndFlush(new Project(orgId, req.name().trim(), slug, req.description(), userId));
        environments.save(new Environment(orgId, p.getId(), "development", "DEVELOPMENT"));
        environments.save(new Environment(orgId, p.getId(), "staging", "STAGING"));
        environments.save(new Environment(orgId, p.getId(), "production", "PRODUCTION"));
        audit.record(orgId, userId, "project.create", "project", p.getId().toString(), Map.of("slug", slug));
        return view(p);
    }

    @Transactional(readOnly = true)
    public List<ProjectView> list(UUID orgId, UUID userId) {
        membership.require(orgId, userId, Role.VIEWER);
        return projects.findByOrganizationIdOrderByCreatedAtDesc(orgId).stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public ProjectView get(UUID orgId, UUID projectId, UUID userId) {
        membership.require(orgId, userId, Role.VIEWER);
        return view(find(orgId, projectId));
    }

    @Transactional
    public ProjectView update(UUID orgId, UUID projectId, UUID userId, UpdateProjectRequest req) {
        membership.require(orgId, userId, Role.DEVELOPER);
        Project p = find(orgId, projectId);
        p.update(req.name().trim(), req.description());
        audit.record(orgId, userId, "project.update", "project", projectId.toString(), Map.of());
        return view(projects.save(p));
    }

    @Transactional
    public void delete(UUID orgId, UUID projectId, UUID userId) {
        membership.require(orgId, userId, Role.ADMIN);
        Project p = find(orgId, projectId);
        projects.delete(p);   // ON DELETE CASCADE removes environments, keys, connections, usage
        audit.record(orgId, userId, "project.delete", "project", projectId.toString(), Map.of("slug", p.getSlug()));
    }

    /** Resolve a project strictly inside an organization; a foreign project id is indistinguishable from a missing one. */
    public Project find(UUID orgId, UUID projectId) {
        return projects.findByIdAndOrganizationId(projectId, orgId).orElseThrow(() -> ApiException.notFound("Project"));
    }

    private ProjectView view(Project p) {
        List<EnvironmentView> envs = environments.findByOrganizationIdAndProjectIdOrderByCreatedAt(p.getOrganizationId(), p.getId())
                .stream().map(e -> new EnvironmentView(e.getId(), e.getName(), e.getKind())).toList();
        return new ProjectView(p.getId(), p.getOrganizationId(), p.getName(), p.getSlug(), p.getDescription(), p.getRegion(), p.getCreatedAt(), envs);
    }
}
