package com.infralio.platform.overview;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.org.MembershipService;
import com.infralio.platform.org.Role;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Dashboard aggregates. Everything is read from real tables; empty tenants simply return zeros. */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/overview")
public class OverviewController {
    public record DeploymentSummary(UUID id, String projectName, String version, String status, OffsetDateTime createdAt) {}
    public record Overview(long projects, long databaseConnections, long apiKeys, long members,
                           long apiRequestsThisPeriod, long cacheHits, long cacheMisses, Double cacheHitRate,
                           long storageBytes, long storageQuotaBytes, long projectQuota, String plan,
                           List<DeploymentSummary> recentDeployments, List<AuditService.AuditEntry> recentActivity) {}

    private final JdbcTemplate jdbc;
    private final MembershipService membership;
    private final AuditService audit;

    public OverviewController(JdbcTemplate jdbc, MembershipService membership, AuditService audit) {
        this.jdbc = jdbc;
        this.membership = membership;
        this.audit = audit;
    }

    @GetMapping
    public Overview get(@PathVariable UUID orgId, Authentication auth) {
        membership.require(orgId, CurrentUser.id(auth), Role.VIEWER);
        long projects = count("SELECT count(*) FROM projects WHERE organization_id = ?", orgId);
        long dbs = count("SELECT count(*) FROM database_connections WHERE organization_id = ?", orgId);
        long keys = count("SELECT count(*) FROM api_keys WHERE organization_id = ? AND revoked_at IS NULL", orgId);
        long members = count("SELECT count(*) FROM organization_members WHERE organization_id = ?", orgId);
        long requests = usage(orgId, "api_requests");
        long hits = usage(orgId, "cache_hits");
        long misses = usage(orgId, "cache_misses");
        Double rate = hits + misses == 0 ? null : (double) hits / (hits + misses);
        long storage = usage(orgId, "storage_bytes");
        var sub = jdbc.query("SELECT plan, quota_projects, quota_storage_bytes FROM subscriptions WHERE organization_id = ? AND status = 'ACTIVE'",
                rs -> rs.next() ? new Object[]{rs.getString(1), rs.getLong(2), rs.getLong(3)} : new Object[]{"NONE", 0L, 0L}, orgId);
        List<DeploymentSummary> deployments = jdbc.query("""
                SELECT d.id, p.name, d.version, d.status, d.created_at FROM deployments d
                JOIN projects p ON p.id = d.project_id AND p.organization_id = d.organization_id
                WHERE d.organization_id = ? ORDER BY d.created_at DESC LIMIT 5""",
                (rs, i) -> new DeploymentSummary(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, OffsetDateTime.class)), orgId);
        return new Overview(projects, dbs, keys, members, requests, hits, misses, rate, storage, (Long) sub[2], (Long) sub[1],
                (String) sub[0], deployments, audit.recent(orgId, 10));
    }

    private long count(String sql, UUID orgId) {
        Long n = jdbc.queryForObject(sql, Long.class, orgId);
        return n == null ? 0 : n;
    }

    private long usage(UUID orgId, String metric) {
        Long n = jdbc.queryForObject("SELECT COALESCE(sum(quantity), 0) FROM usage_records WHERE organization_id = ? AND metric = ? AND period_start >= "
                + com.infralio.platform.common.UsageService.MONTH_START, Long.class, orgId, metric);
        return n == null ? 0 : n;
    }
}
