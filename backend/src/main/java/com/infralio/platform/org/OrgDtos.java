package com.infralio.platform.org;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class OrgDtos {
    private OrgDtos() {}

    public record CreateOrgRequest(@NotBlank @Size(max = 120) String name,
            @Pattern(regexp = com.infralio.platform.common.Slugs.REGEX, message = "lowercase letters, digits and hyphens only") String slug) {}
    public record OrgView(UUID id, String name, String slug, Role role, Instant createdAt) {}
    public record MemberView(UUID userId, String email, String displayName, Role role, Instant joinedAt) {}
    public record AddMemberRequest(@NotBlank @Email String email, @NotNull Role role) {}
    public record ChangeRoleRequest(@NotNull Role role) {}
}
