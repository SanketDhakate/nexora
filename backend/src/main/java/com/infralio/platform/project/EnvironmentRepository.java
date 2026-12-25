package com.infralio.platform.project;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EnvironmentRepository extends JpaRepository<Environment, UUID> {
    List<Environment> findByOrganizationIdAndProjectIdOrderByCreatedAt(UUID organizationId, UUID projectId);
}
