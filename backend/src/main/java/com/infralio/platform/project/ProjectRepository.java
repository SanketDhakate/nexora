package com.infralio.platform.project;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Every finder is scoped by organization id: there is intentionally no unscoped lookup by project id. */
public interface ProjectRepository extends JpaRepository<Project, UUID> {
    List<Project> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);
    Optional<Project> findByIdAndOrganizationId(UUID id, UUID organizationId);
    boolean existsByOrganizationIdAndSlug(UUID organizationId, String slug);
    long countByOrganizationId(UUID organizationId);
}
