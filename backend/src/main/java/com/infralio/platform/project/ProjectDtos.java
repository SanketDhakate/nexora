package com.infralio.platform.project;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ProjectDtos {
    private ProjectDtos() {}

    public record CreateProjectRequest(@NotBlank @Size(max = 120) String name,
            @Pattern(regexp = com.infralio.platform.common.Slugs.REGEX, message = "lowercase letters, digits and hyphens only") String slug,
            @Size(max = 500) String description) {}
    public record UpdateProjectRequest(@NotBlank @Size(max = 120) String name, @Size(max = 500) String description) {}
    public record EnvironmentView(UUID id, String name, String kind) {}
    public record ProjectView(UUID id, UUID organizationId, String name, String slug, String description, String region,
                              Instant createdAt, List<EnvironmentView> environments) {}
}
