package com.infralio.platform.router;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.databases.DbRequest;
import com.infralio.platform.gateway.ApiPrincipal;
import com.infralio.platform.gateway.ApiKeyAuthFilter;
import com.infralio.platform.org.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Console CRUD for routing rules + data-plane entry point (/data/v1/db/query). */
@RestController
public class RuleController {
    public record RuleRequest(@NotBlank @Size(max = 120) String name, @Min(0) @Max(100000) Integer priority,
            @Pattern(regexp = "ANY|READ|WRITE") String operation, @NotBlank @Size(max = 200) String targetPattern,
            @NotNull UUID primaryConnectionId, UUID fallbackConnectionId, @Min(0) @Max(86400) Integer cacheTtlSeconds,
            @Min(100) @Max(60000) Integer timeoutMs, Boolean enabled) {}

    private final JdbcTemplate jdbc;
    private final ProjectAccess access;
    private final RouterService router;
    private final AuditService audit;

    public RuleController(JdbcTemplate jdbc, ProjectAccess access, RouterService router, AuditService audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.router = router;
        this.audit = audit;
    }

    private static final String COLS = "id, name, priority, operation, target_pattern AS \"targetPattern\", primary_connection_id AS \"primaryConnectionId\", fallback_connection_id AS \"fallbackConnectionId\", cache_ttl_seconds AS \"cacheTtlSeconds\", timeout_ms AS \"timeoutMs\", enabled, created_at AS \"createdAt\"";

    @GetMapping("/api/v1/orgs/{orgId}/projects/{projectId}/router/rules")
    public List<Map<String, Object>> list(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), Role.VIEWER);
        List<Map<String, Object>> rules = Rows.list(jdbc, "SELECT " + COLS + " FROM routing_rules WHERE organization_id = ? AND project_id = ? ORDER BY priority, created_at", orgId, projectId);
        Map<UUID, Map<String, Object>> st = router.statsSnapshot(rules.stream().map(r -> (UUID) r.get("id")).toList());
        rules.forEach(r -> r.put("stats", st.get((UUID) r.get("id"))));
        return rules;
    }

    private void checkConnections(UUID orgId, UUID projectId, RuleRequest req) {
        for (UUID c : Arrays.asList(req.primaryConnectionId(), req.fallbackConnectionId())) {
            if (c == null) continue;
            Integer n = jdbc.queryForObject("SELECT count(*) FROM database_connections WHERE id = ? AND organization_id = ? AND project_id = ?", Integer.class, c, orgId, projectId);
            if (n == null || n == 0) throw ApiException.badRequest("INVALID_CONNECTION", "Connection does not belong to this project");
        }
        if (req.fallbackConnectionId() != null && req.fallbackConnectionId().equals(req.primaryConnectionId()))
            throw ApiException.badRequest("INVALID_CONNECTION", "Fallback must differ from primary");
    }

    @PostMapping("/api/v1/orgs/{orgId}/projects/{projectId}/router/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody RuleRequest req, Authentication a) {
        UUID uid = CurrentUser.id(a);
        access.require(orgId, projectId, uid, Role.ADMIN);
        checkConnections(orgId, projectId, req);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO routing_rules (id, organization_id, project_id, name, priority, operation, target_pattern, primary_connection_id, fallback_connection_id, cache_ttl_seconds, timeout_ms, enabled)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id, orgId, projectId, req.name().trim(), req.priority() == null ? 100 : req.priority(), req.operation() == null ? "ANY" : req.operation(),
                req.targetPattern(), req.primaryConnectionId(), req.fallbackConnectionId(), req.cacheTtlSeconds() == null ? 0 : req.cacheTtlSeconds(),
                req.timeoutMs() == null ? 5000 : req.timeoutMs(), req.enabled() == null || req.enabled());
        router.invalidateRules(projectId);
        audit.record(orgId, uid, "router.rule_create", "routing_rule", id.toString(), Map.of());
        return Rows.one(jdbc, "SELECT " + COLS + " FROM routing_rules WHERE id = ?", id);
    }

    @PutMapping("/api/v1/orgs/{orgId}/projects/{projectId}/router/rules/{ruleId}")
    public Map<String, Object> update(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID ruleId, @Valid @RequestBody RuleRequest req, Authentication a) {
        UUID uid = CurrentUser.id(a);
        access.require(orgId, projectId, uid, Role.ADMIN);
        checkConnections(orgId, projectId, req);
        int n = jdbc.update("""
                UPDATE routing_rules SET name = ?, priority = ?, operation = ?, target_pattern = ?, primary_connection_id = ?, fallback_connection_id = ?, cache_ttl_seconds = ?, timeout_ms = ?, enabled = ?
                WHERE id = ? AND organization_id = ? AND project_id = ?""",
                req.name().trim(), req.priority() == null ? 100 : req.priority(), req.operation() == null ? "ANY" : req.operation(), req.targetPattern(),
                req.primaryConnectionId(), req.fallbackConnectionId(), req.cacheTtlSeconds() == null ? 0 : req.cacheTtlSeconds(),
                req.timeoutMs() == null ? 5000 : req.timeoutMs(), req.enabled() == null || req.enabled(), ruleId, orgId, projectId);
        if (n == 0) throw ApiException.notFound("Routing rule");
        router.invalidateRules(projectId);
        audit.record(orgId, uid, "router.rule_update", "routing_rule", ruleId.toString(), Map.of());
        return Rows.one(jdbc, "SELECT " + COLS + " FROM routing_rules WHERE id = ?", ruleId);
    }

    @DeleteMapping("/api/v1/orgs/{orgId}/projects/{projectId}/router/rules/{ruleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID ruleId, Authentication a) {
        UUID uid = CurrentUser.id(a);
        access.require(orgId, projectId, uid, Role.ADMIN);
        if (jdbc.update("DELETE FROM routing_rules WHERE id = ? AND organization_id = ? AND project_id = ?", ruleId, orgId, projectId) == 0) throw ApiException.notFound("Routing rule");
        router.invalidateRules(projectId);
        audit.record(orgId, uid, "router.rule_delete", "routing_rule", ruleId.toString(), Map.of());
    }

    /** Console "try it": reads need DEVELOPER, writes ADMIN. Goes through the real router. */
    @PostMapping("/api/v1/orgs/{orgId}/projects/{projectId}/router/execute")
    public RouterService.Result consoleExecute(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestBody DbRequest req, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), req.isRead() ? Role.DEVELOPER : Role.ADMIN);
        return router.execute(orgId, projectId, req);
    }

    @PostMapping("/data/v1/db/query")
    public Map<String, Object> dataPlane(@RequestBody DbRequest req, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require(req.isRead() ? "database:read" : "database:write");
        RouterService.Result r = router.execute(p.orgId(), p.projectId(), req);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("rule", r.rule());
        meta.put("cached", r.cached());
        meta.put("failover", r.failover());
        meta.put("latencyMs", r.latencyMs());
        return Map.of("data", r.data() == null ? Collections.emptyList() : r.data(), "meta", meta);
    }
}
