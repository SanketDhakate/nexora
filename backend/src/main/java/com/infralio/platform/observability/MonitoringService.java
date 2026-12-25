package com.infralio.platform.observability;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.notifications.NotificationService;
import com.infralio.platform.org.Role;
import jakarta.annotation.PreDestroy;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Uptime monitors (HTTP checks), alert rules and the evaluator that fires them. */
@Service
public class MonitoringService {
    public record MonitorRequest(@NotBlank @Size(max = 120) String name, @NotBlank @Size(max = 500) String url,
                                 @Min(30) @Max(86400) Integer intervalSeconds, @Min(100) @Max(599) Integer expectedStatus, Boolean enabled) {}
    public record AlertRequest(@NotBlank @Size(max = 120) String name, @NotBlank @jakarta.validation.constraints.Pattern(regexp = "ERROR_RATE|LATENCY_P95|UPTIME|ERROR_COUNT") String metric,
                               @NotNull Double threshold, @Min(1) @Max(1440) Integer windowMinutes, @Email @Size(max = 254) String notifyEmail, Boolean enabled) {}

    private final JdbcTemplate jdbc;
    private final ProjectAccess access;
    private final HostGuard hostGuard;
    private final AuditService audit;
    private final ObservabilityService obs;
    private final NotificationService notifications;
    private final ApplicationEventPublisher events;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public MonitoringService(JdbcTemplate jdbc, ProjectAccess access, HostGuard hostGuard, AuditService audit, ObservabilityService obs,
                             NotificationService notifications, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.access = access;
        this.hostGuard = hostGuard;
        this.audit = audit;
        this.obs = obs;
        this.notifications = notifications;
        this.events = events;
    }

    @PreDestroy void shutdown() { pool.shutdown(); }

    private static final String MON = "id, name, url, interval_seconds AS \"intervalSeconds\", expected_status AS \"expectedStatus\", enabled, last_ok AS \"lastOk\", last_checked_at AS \"lastCheckedAt\", created_at AS \"createdAt\"";
    private static final String ALR = "id, name, metric, threshold, window_minutes AS \"windowMinutes\", notify_email AS \"notifyEmail\", enabled, last_triggered_at AS \"lastTriggeredAt\", created_at AS \"createdAt\"";

    public List<Map<String, Object>> monitors(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.VIEWER);
        return Rows.list(jdbc, "SELECT " + MON + " FROM monitors WHERE organization_id = ? AND project_id = ? ORDER BY name", org, project);
    }

    public Map<String, Object> createMonitor(UUID org, UUID project, UUID uid, MonitorRequest r) {
        access.require(org, project, uid, Role.DEVELOPER);
        hostGuard.checkUrl(r.url());
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO monitors (id, organization_id, project_id, name, url, interval_seconds, expected_status, enabled) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, org, project, r.name().trim(), r.url(), r.intervalSeconds() == null ? 60 : r.intervalSeconds(), r.expectedStatus() == null ? 200 : r.expectedStatus(), r.enabled() == null || r.enabled());
        audit.record(org, uid, "monitor.create", "monitor", id.toString(), Map.of());
        return Rows.one(jdbc, "SELECT " + MON + " FROM monitors WHERE id = ?", id);
    }

    public void deleteMonitor(UUID org, UUID project, UUID uid, UUID id) {
        access.require(org, project, uid, Role.DEVELOPER);
        if (jdbc.update("DELETE FROM monitors WHERE id = ? AND organization_id = ? AND project_id = ?", id, org, project) == 0) throw ApiException.notFound("Monitor");
    }

    public List<Map<String, Object>> checks(UUID org, UUID project, UUID uid, UUID monitorId) {
        access.require(org, project, uid, Role.VIEWER);
        return Rows.list(jdbc, """
                SELECT c.ok, c.status_code AS "statusCode", c.latency_ms AS "latencyMs", c.error, c.checked_at AS "checkedAt"
                FROM monitor_checks c JOIN monitors m ON m.id = c.monitor_id WHERE m.id = ? AND m.organization_id = ? AND m.project_id = ?
                ORDER BY c.checked_at DESC LIMIT 100""", monitorId, org, project);
    }

    @Scheduled(fixedDelay = 10_000)
    public void runDueChecks() {
        List<Map<String, Object>> due = jdbc.queryForList("""
                UPDATE monitors SET last_checked_at = now()
                WHERE id IN (SELECT id FROM monitors WHERE enabled AND (last_checked_at IS NULL OR last_checked_at + (interval_seconds * interval '1 second') <= now())
                             ORDER BY last_checked_at NULLS FIRST LIMIT 20 FOR UPDATE SKIP LOCKED)
                RETURNING id, url, expected_status""");
        for (Map<String, Object> m : due) pool.submit(() -> check(m));
    }

    private void check(Map<String, Object> m) {
        UUID id = (UUID) m.get("id");
        long t0 = System.nanoTime();
        boolean ok = false;
        Integer status = null;
        String error = null;
        try {
            URI uri = hostGuard.checkUrl((String) m.get("url"));
            HttpResponse<Void> res = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).header("User-Agent", "Infralio-Uptime/1").GET().build(), HttpResponse.BodyHandlers.discarding());
            status = res.statusCode();
            ok = status == ((Number) m.get("expected_status")).intValue();
            if (!ok) error = "unexpected status " + status;
        } catch (Exception e) {
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
        int ms = (int) ((System.nanoTime() - t0) / 1_000_000);
        jdbc.update("INSERT INTO monitor_checks (monitor_id, ok, status_code, latency_ms, error) VALUES (?, ?, ?, ?, ?)", id, ok, status, ms, error == null ? null : error.substring(0, Math.min(error.length(), 290)));
        jdbc.update("UPDATE monitors SET last_ok = ? WHERE id = ?", ok, id);
    }

    // ---- alerts ----
    public List<Map<String, Object>> alertRules(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.VIEWER);
        return Rows.list(jdbc, "SELECT " + ALR + " FROM alert_rules WHERE organization_id = ? AND project_id = ? ORDER BY name", org, project);
    }

    public Map<String, Object> createAlert(UUID org, UUID project, UUID uid, AlertRequest r) {
        access.require(org, project, uid, Role.ADMIN);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO alert_rules (id, organization_id, project_id, name, metric, threshold, window_minutes, notify_email, enabled) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, org, project, r.name().trim(), r.metric(), r.threshold(), r.windowMinutes() == null ? 5 : r.windowMinutes(), r.notifyEmail(), r.enabled() == null || r.enabled());
        audit.record(org, uid, "alert.create", "alert_rule", id.toString(), Map.of());
        return Rows.one(jdbc, "SELECT " + ALR + " FROM alert_rules WHERE id = ?", id);
    }

    public void deleteAlert(UUID org, UUID project, UUID uid, UUID id) {
        access.require(org, project, uid, Role.ADMIN);
        if (jdbc.update("DELETE FROM alert_rules WHERE id = ? AND organization_id = ? AND project_id = ?", id, org, project) == 0) throw ApiException.notFound("Alert rule");
    }

    public List<Map<String, Object>> alertEvents(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.VIEWER);
        return Rows.list(jdbc, "SELECT e.id, r.name AS \"ruleName\", e.message, e.value, e.created_at AS \"createdAt\" FROM alert_events e JOIN alert_rules r ON r.id = e.rule_id WHERE e.organization_id = ? AND e.project_id = ? ORDER BY e.id DESC LIMIT 100", org, project);
    }

    /** Pure decision function (unit-tested): does this metric value breach the rule? */
    public static boolean breaches(String metric, double threshold, double value) {
        return switch (metric) {
            case "UPTIME" -> value < threshold;
            default -> value > threshold;
        };
    }

    @Scheduled(fixedDelay = 60_000)
    public void evaluateAlerts() {
        List<Map<String, Object>> rules = jdbc.queryForList("""
                SELECT id, organization_id, project_id, name, metric, threshold, window_minutes, notify_email FROM alert_rules
                WHERE enabled AND (last_triggered_at IS NULL OR last_triggered_at < now() - (window_minutes * interval '1 minute'))""");
        for (Map<String, Object> r : rules) {
            try { evaluate(r); } catch (RuntimeException e) { /* one bad rule must not stop the rest */ }
        }
    }

    private void evaluate(Map<String, Object> r) {
        UUID org = (UUID) r.get("organization_id"), project = (UUID) r.get("project_id"), id = (UUID) r.get("id");
        String metric = (String) r.get("metric");
        int window = ((Number) r.get("window_minutes")).intValue();
        double threshold = ((Number) r.get("threshold")).doubleValue();
        Double value = null;
        switch (metric) {
            case "ERROR_RATE", "LATENCY_P95" -> {
                Map<String, Object> s = Rows.one(jdbc, """
                        SELECT count(*) AS n, count(*) FILTER (WHERE status >= 500) AS errs,
                               COALESCE(percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms), 0) AS p95
                        FROM api_request_logs WHERE organization_id = ? AND project_id = ? AND created_at >= now() - (? * interval '1 minute')""", org, project, window);
                long n = ((Number) s.get("n")).longValue();
                if (n >= 10) value = metric.equals("ERROR_RATE") ? 100.0 * ((Number) s.get("errs")).doubleValue() / n : ((Number) s.get("p95")).doubleValue();   // need a minimal sample
            }
            case "ERROR_COUNT" -> value = jdbc.queryForObject("SELECT count(*) FROM error_events WHERE organization_id = ? AND project_id = ? AND created_at >= now() - (? * interval '1 minute')", Double.class, org, project, window);
            case "UPTIME" -> value = obs.uptime(org, project, Math.max(1, (int) Math.ceil(window / 60.0)));
            default -> { }
        }
        if (value == null || !breaches(metric, threshold, value)) return;
        String msg = String.format(Locale.ROOT, "%s is %.2f (threshold %.2f, window %d min)", metric, value, threshold, window);
        jdbc.update("INSERT INTO alert_events (organization_id, project_id, rule_id, message, value) VALUES (?, ?, ?, ?, ?)", org, project, id, msg, value);
        jdbc.update("UPDATE alert_rules SET last_triggered_at = now() WHERE id = ?", id);
        String email = (String) r.get("notify_email");
        if (email != null && !email.isBlank())
            notifications.enqueue(org, project, new NotificationService.SendRequest("EMAIL", email, null, "[Infralio] Alert: " + r.get("name"), msg, Map.of()));
        events.publishEvent(new PlatformEvent(org, project, "alert.triggered", Map.of("rule", r.get("name"), "metric", metric, "value", value, "message", msg)));
    }
}
