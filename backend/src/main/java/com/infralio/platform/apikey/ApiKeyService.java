package com.infralio.platform.apikey;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.ApiException;
import com.infralio.platform.common.PlatformEvent;
import com.infralio.platform.common.Tokens;
import org.springframework.context.ApplicationEventPublisher;
import com.infralio.platform.org.MembershipService;
import com.infralio.platform.org.Role;
import com.infralio.platform.project.ProjectService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApiKeyService {
    public static final Set<String> ALLOWED_SCOPES =
            Set.of("database:read", "database:write", "cache:read", "cache:write", "storage:read", "storage:write", "auth:admin",
                    "auth:users", "realtime:publish", "realtime:subscribe", "notifications:send", "workflows:trigger", "ai:invoke",
                    "errors:write", "secrets:read", "events:publish");

    public record CreateApiKeyRequest(@NotBlank @Size(max = 120) String name, @NotEmpty List<String> scopes, Integer expiresInDays) {}
    public record ApiKeyView(UUID id, String name, String prefix, List<String> scopes, Instant createdAt, Instant expiresAt,
                             Instant lastUsedAt, Instant revokedAt) {}
    /** The only response that ever contains the full key. */
    public record ApiKeyCreated(ApiKeyView key, String secret) {}

    private final ApiKeyRepository keys;
    private final ProjectService projects;
    private final MembershipService membership;
    private final AuditService audit;
    private final ApplicationEventPublisher events;

    public ApiKeyService(ApiKeyRepository keys, ProjectService projects, MembershipService membership, AuditService audit, ApplicationEventPublisher events) {
        this.events = events;
        this.keys = keys;
        this.projects = projects;
        this.membership = membership;
        this.audit = audit;
    }

    @Transactional
    public ApiKeyCreated create(UUID orgId, UUID projectId, UUID userId, CreateApiKeyRequest req) {
        membership.require(orgId, userId, Role.ADMIN);
        projects.find(orgId, projectId);
        for (String s : req.scopes())
            if (!ALLOWED_SCOPES.contains(s)) throw ApiException.badRequest("INVALID_SCOPE", "Unknown scope: " + s);
        if (req.expiresInDays() != null && (req.expiresInDays() < 1 || req.expiresInDays() > 3650))
            throw ApiException.badRequest("INVALID_EXPIRY", "expiresInDays must be between 1 and 3650");
        String secret = "nxk_" + Tokens.random(32);
        Instant expires = req.expiresInDays() == null ? null : Instant.now().plus(req.expiresInDays(), ChronoUnit.DAYS);
        ApiKey k = keys.save(new ApiKey(orgId, projectId, req.name().trim(), secret.substring(0, 12), Tokens.sha256Hex(secret),
                req.scopes().stream().distinct().toArray(String[]::new), userId, expires));
        audit.record(orgId, userId, "apikey.create", "api_key", k.getId().toString(), Map.of("projectId", projectId.toString()));
        events.publishEvent(new PlatformEvent(orgId, projectId, "api_key.created", Map.of("keyId", k.getId().toString(), "name", k.getName())));
        return new ApiKeyCreated(view(k), secret);
    }

    @Transactional(readOnly = true)
    public List<ApiKeyView> list(UUID orgId, UUID projectId, UUID userId) {
        membership.require(orgId, userId, Role.DEVELOPER);
        projects.find(orgId, projectId);
        return keys.findByOrganizationIdAndProjectIdOrderByCreatedAtDesc(orgId, projectId).stream().map(ApiKeyService::view).toList();
    }

    @Transactional
    public void revoke(UUID orgId, UUID projectId, UUID keyId, UUID userId) {
        membership.require(orgId, userId, Role.ADMIN);
        projects.find(orgId, projectId);
        ApiKey k = keys.findByIdAndOrganizationIdAndProjectId(keyId, orgId, projectId).orElseThrow(() -> ApiException.notFound("API key"));
        k.revoke();
        keys.save(k);
        audit.record(orgId, userId, "apikey.revoke", "api_key", keyId.toString(), Map.of());
    }

    private static ApiKeyView view(ApiKey k) {
        return new ApiKeyView(k.getId(), k.getName(), k.getKeyPrefix(), List.of(k.getScopes()), k.getCreatedAt(),
                k.getExpiresAt(), k.getLastUsedAt(), k.getRevokedAt());
    }
}
