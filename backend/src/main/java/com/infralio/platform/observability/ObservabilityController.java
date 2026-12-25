package com.infralio.platform.observability;

import com.fasterxml.jackson.databind.JsonNode;
import com.infralio.platform.common.*;
import com.infralio.platform.gateway.ApiKeyAuthFilter;
import com.infralio.platform.gateway.ApiPrincipal;
import com.infralio.platform.observability.MonitoringService.*;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class ObservabilityController {
    public record ErrorReport(String message, String stack, String level, JsonNode context) {}
    private final ObservabilityService obs;
    private final MonitoringService mon;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;

    public ObservabilityController(ObservabilityService obs, MonitoringService mon, JdbcTemplate jdbc, ApplicationEventPublisher events) {
        this.obs = obs;
        this.mon = mon;
        this.jdbc = jdbc;
        this.events = events;
    }

    private static final String P = "/api/v1/orgs/{orgId}/projects/{projectId}";

    @GetMapping(P + "/observability/metrics")
    public Map<String, Object> metrics(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestParam(defaultValue = "24") int hours, Authentication a) {
        return obs.metricsFor(orgId, projectId, CurrentUser.id(a), hours);
    }

    @GetMapping(P + "/observability/logs")
    public List<Map<String, Object>> logs(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestParam(required = false) String statusClass,
                                          @RequestParam(required = false) String path, @RequestParam(defaultValue = "100") int limit, Authentication a) {
        return obs.logs(orgId, projectId, CurrentUser.id(a), statusClass, path, limit);
    }

    @GetMapping(P + "/observability/errors")
    public List<Map<String, Object>> errors(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return obs.errors(orgId, projectId, CurrentUser.id(a)); }

    @GetMapping("/api/v1/orgs/{orgId}/resources")
    public Map<String, Object> resources(@PathVariable UUID orgId, Authentication a) { return obs.resources(orgId, CurrentUser.id(a)); }

    @GetMapping("/api/v1/orgs/{orgId}/cost")
    public Map<String, Object> cost(@PathVariable UUID orgId, Authentication a) { return obs.cost(orgId, CurrentUser.id(a)); }

    @GetMapping(P + "/monitors")
    public List<Map<String, Object>> monitors(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return mon.monitors(orgId, projectId, CurrentUser.id(a)); }

    @PostMapping(P + "/monitors")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createMonitor(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody MonitorRequest r, Authentication a) { return mon.createMonitor(orgId, projectId, CurrentUser.id(a), r); }

    @DeleteMapping(P + "/monitors/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMonitor(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { mon.deleteMonitor(orgId, projectId, CurrentUser.id(a), id); }

    @GetMapping(P + "/monitors/{id}/checks")
    public List<Map<String, Object>> checks(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return mon.checks(orgId, projectId, CurrentUser.id(a), id); }

    @GetMapping(P + "/alerts")
    public List<Map<String, Object>> alerts(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return mon.alertRules(orgId, projectId, CurrentUser.id(a)); }

    @PostMapping(P + "/alerts")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createAlert(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody AlertRequest r, Authentication a) { return mon.createAlert(orgId, projectId, CurrentUser.id(a), r); }

    @DeleteMapping(P + "/alerts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAlert(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { mon.deleteAlert(orgId, projectId, CurrentUser.id(a), id); }

    @GetMapping(P + "/alert-events")
    public List<Map<String, Object>> alertEvents(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return mon.alertEvents(orgId, projectId, CurrentUser.id(a)); }

    /** SDK error tracking. Same fingerprint within the hour is stored but only the first emits an error.reported event. */
    @PostMapping("/data/v1/errors")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> report(@RequestBody ErrorReport r, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("errors:write");
        if (r.message() == null || r.message().isBlank()) throw ApiException.badRequest("MESSAGE_REQUIRED", "message is required");
        String message = r.message().substring(0, Math.min(r.message().length(), 1000));
        String stack = r.stack() == null ? null : r.stack().substring(0, Math.min(r.stack().length(), 20000));
        String firstFrame = stack == null ? "" : stack.lines().skip(1).findFirst().orElse("").trim();
        String fp = Tokens.sha256Hex(message.lines().findFirst().orElse("") + "|" + firstFrame);
        String level = r.level() != null && r.level().matches("(?i)DEBUG|INFO|WARN|ERROR|FATAL") ? r.level().toUpperCase(Locale.ROOT) : "ERROR";
        Integer recent = jdbc.queryForObject("SELECT count(*) FROM error_events WHERE project_id = ? AND fingerprint = ? AND created_at >= now() - interval '1 hour'", Integer.class, p.projectId(), fp);
        jdbc.update("INSERT INTO error_events (organization_id, project_id, fingerprint, message, stack, level, context) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)",
                p.orgId(), p.projectId(), fp, message, stack, level, r.context() == null ? "{}" : r.context().toString());
        if (recent != null && recent == 0) events.publishEvent(new PlatformEvent(p.orgId(), p.projectId(), "error.reported", Map.of("message", message, "level", level, "fingerprint", fp)));
        return Map.of("fingerprint", fp);
    }
}
