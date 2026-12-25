package com.infralio.platform.observability;

import com.infralio.platform.common.*;
import com.infralio.platform.org.MembershipService;
import com.infralio.platform.org.Role;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Read models over api_request_logs, monitor_checks and error_events. All queries are scoped by (organization_id, project_id). */
@Service
public class ObservabilityService {
    private final JdbcTemplate jdbc;
    private final ProjectAccess access;
    private final MembershipService membership;
    private final InfralioProperties props;

    public ObservabilityService(JdbcTemplate jdbc, ProjectAccess access, MembershipService membership, InfralioProperties props) {
        this.jdbc = jdbc;
        this.access = access;
        this.membership = membership;
        this.props = props;
    }

    static int bucketSeconds(int hours) { return hours <= 6 ? 300 : hours <= 48 ? 3600 : 21600; }

    /** Summary + time series for the window. Also used by alerting and AI recommendations. */
    public Map<String, Object> metrics(UUID orgId, UUID projectId, int hours) {
        int h = Math.max(1, Math.min(hours, 24 * 30));
        Map<String, Object> summary = Rows.one(jdbc, """
                SELECT count(*) AS requests, count(*) FILTER (WHERE status >= 500) AS errors, count(*) FILTER (WHERE status >= 400 AND status < 500) AS "clientErrors",
                       COALESCE(percentile_cont(0.5) WITHIN GROUP (ORDER BY latency_ms), 0) AS p50,
                       COALESCE(percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms), 0) AS p95,
                       COALESCE(percentile_cont(0.99) WITHIN GROUP (ORDER BY latency_ms), 0) AS p99
                FROM api_request_logs WHERE organization_id = ? AND project_id = ? AND created_at >= now() - (? * interval '1 hour')""", orgId, projectId, h);
        long req = ((Number) summary.get("requests")).longValue(), err = ((Number) summary.get("errors")).longValue();
        Map<String, Object> out = new LinkedHashMap<>(summary);
        out.put("errorRate", req == 0 ? 0.0 : (double) err / req);
        int b = bucketSeconds(h);
        out.put("bucketSeconds", b);
        out.put("series", Rows.list(jdbc, """
                SELECT to_timestamp(floor(extract(epoch FROM created_at) / ?) * ?) AS ts, count(*) AS requests, count(*) FILTER (WHERE status >= 500) AS errors,
                       COALESCE(avg(latency_ms), 0) AS "avgLatencyMs"
                FROM api_request_logs WHERE organization_id = ? AND project_id = ? AND created_at >= now() - (? * interval '1 hour')
                GROUP BY 1 ORDER BY 1""", b, b, orgId, projectId, h));
        out.put("uptimePercent", uptime(orgId, projectId, h));
        return out;
    }

    public Double uptime(UUID orgId, UUID projectId, int hours) {
        return jdbc.query("""
                SELECT 100.0 * count(*) FILTER (WHERE c.ok) / NULLIF(count(*), 0) FROM monitor_checks c JOIN monitors m ON m.id = c.monitor_id
                WHERE m.organization_id = ? AND m.project_id = ? AND c.checked_at >= now() - (? * interval '1 hour')""",
                rs -> { if (!rs.next()) return null; double v = rs.getDouble(1); return rs.wasNull() ? null : v; }, orgId, projectId, hours);
    }

    public Map<String, Object> metricsFor(UUID orgId, UUID projectId, UUID userId, int hours) {
        access.require(orgId, projectId, userId, Role.VIEWER);
        return metrics(orgId, projectId, hours);
    }

    public List<Map<String, Object>> logs(UUID orgId, UUID projectId, UUID userId, String statusClass, String pathContains, int limit) {
        access.require(orgId, projectId, userId, Role.DEVELOPER);
        int lim = Math.max(1, Math.min(limit, 500));
        int lo = 0, hi = 1000;
        if (statusClass != null && statusClass.matches("[2345]xx")) { lo = (statusClass.charAt(0) - '0') * 100; hi = lo + 100; }
        String like = pathContains == null || pathContains.isBlank() ? "%" : "%" + pathContains.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return Rows.list(jdbc, """
                SELECT id, method, path, status, latency_ms AS "latencyMs", api_key_id AS "apiKeyId", ip_address AS "ip", created_at AS "createdAt"
                FROM api_request_logs WHERE organization_id = ? AND project_id = ? AND status >= ? AND status < ? AND path LIKE ?
                ORDER BY id DESC LIMIT ?""", orgId, projectId, lo, hi, like, lim);
    }

    public List<Map<String, Object>> errors(UUID orgId, UUID projectId, UUID userId) {
        access.require(orgId, projectId, userId, Role.DEVELOPER);
        return Rows.list(jdbc, """
                SELECT fingerprint, max(message) AS message, count(*) AS count, max(level) AS level, min(created_at) AS "firstSeen", max(created_at) AS "lastSeen",
                       (array_agg(stack ORDER BY created_at DESC))[1] AS stack
                FROM error_events WHERE organization_id = ? AND project_id = ? AND created_at >= now() - interval '30 days'
                GROUP BY fingerprint ORDER BY max(created_at) DESC LIMIT 100""", orgId, projectId);
    }

    /** Org-level resource view. Platform-wide numbers (JVM, whole-database size) are only shown to admins of self-hosted installs. */
    public Map<String, Object> resources(UUID orgId, UUID userId) {
        Role role = membership.require(orgId, userId, Role.VIEWER);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("storageBytes", jdbc.queryForObject("SELECT COALESCE(sum(size_bytes), 0) FROM storage_objects WHERE organization_id = ?", Long.class, orgId));
        out.put("projects", jdbc.queryForObject("SELECT count(*) FROM projects WHERE organization_id = ?", Long.class, orgId));
        out.put("requests24h", jdbc.queryForObject("SELECT count(*) FROM api_request_logs WHERE organization_id = ? AND created_at >= now() - interval '24 hours'", Long.class, orgId));
        if (props.selfHosted() && role.atLeast(Role.ADMIN)) {
            Runtime rt = Runtime.getRuntime();
            var os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            Map<String, Object> platform = new LinkedHashMap<>();
            platform.put("heapUsedBytes", rt.totalMemory() - rt.freeMemory());
            platform.put("heapMaxBytes", rt.maxMemory());
            platform.put("processors", rt.availableProcessors());
            platform.put("systemLoad", os.getSystemLoadAverage());
            platform.put("threads", java.lang.management.ManagementFactory.getThreadMXBean().getThreadCount());
            platform.put("databaseBytes", jdbc.queryForObject("SELECT pg_database_size(current_database())", Long.class));
            out.put("platform", platform);
        }
        return out;
    }

    /** Monthly cost estimate from metered usage x configured unit prices, with per-project breakdown. */
    public Map<String, Object> cost(UUID orgId, UUID userId) {
        membership.require(orgId, userId, Role.ADMIN);
        InfralioProperties.Pricing price = props.pricing();
        List<Map<String, Object>> perProject = new ArrayList<>();
        double total = 0;
        List<Map<String, Object>> rows = Rows.list(jdbc, """
                SELECT p.id AS "projectId", p.name AS name,
                  COALESCE(sum(u.quantity) FILTER (WHERE u.metric = 'api_requests'), 0) AS requests,
                  COALESCE(sum(u.quantity) FILTER (WHERE u.metric = 'storage_bytes'), 0) AS "storageBytes",
                  COALESCE((SELECT sum(prompt_tokens + completion_tokens) FROM ai_usage a WHERE a.project_id = p.id AND a.created_at >= """ + UsageService.MONTH_START + """
                  ), 0) AS "aiTokens"
                FROM projects p LEFT JOIN usage_records u ON u.project_id = p.id AND u.period_start >= """ + UsageService.MONTH_START + """
                 WHERE p.organization_id = ? GROUP BY p.id, p.name ORDER BY p.name""", orgId);
        for (Map<String, Object> r : rows) {
            double requests = ((Number) r.get("requests")).doubleValue() / 1_000_000.0 * price.perMillionRequestsUsd();
            double storage = ((Number) r.get("storageBytes")).doubleValue() / (1024.0 * 1024 * 1024) * price.perGbStorageUsd();
            double ai = ((Number) r.get("aiTokens")).doubleValue() / 1_000_000.0 * price.perMillionAiTokensUsd();
            double sum = requests + storage + ai;
            total += sum;
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put("requestsUsd", round(requests));
            m.put("storageUsd", round(storage));
            m.put("aiUsd", round(ai));
            m.put("totalUsd", round(sum));
            perProject.add(m);
        }
        return Map.of("currency", "USD", "totalUsd", round(total), "projects", perProject,
                "pricing", Map.of("perMillionRequestsUsd", price.perMillionRequestsUsd(), "perGbStorageUsd", price.perGbStorageUsd(), "perMillionAiTokensUsd", price.perMillionAiTokensUsd()));
    }

    static double round(double v) { return Math.round(v * 10000.0) / 10000.0; }

    /** Retention: bounded tables are pruned nightly. */
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 17 3 * * *")
    public void prune() {
        jdbc.update("DELETE FROM api_request_logs WHERE created_at < now() - interval '30 days'");
        jdbc.update("DELETE FROM monitor_checks WHERE checked_at < now() - interval '30 days'");
        jdbc.update("DELETE FROM error_events WHERE created_at < now() - interval '90 days'");
        jdbc.update("DELETE FROM alert_events WHERE created_at < now() - interval '90 days'");
        jdbc.update("DELETE FROM webhook_deliveries WHERE created_at < now() - interval '30 days'");
        jdbc.update("DELETE FROM notification_deliveries WHERE created_at < now() - interval '90 days'");
        jdbc.update("DELETE FROM oauth_login_codes WHERE expires_at < now() - interval '1 day'");
        jdbc.update("DELETE FROM password_reset_tokens WHERE expires_at < now() - interval '7 days'");
        jdbc.update("DELETE FROM refresh_tokens WHERE expires_at < now() - interval '7 days'");
    }
}
