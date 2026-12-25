package com.infralio.platform.workflows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.Role;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkflowService {
    public record WorkflowRequest(@NotBlank @Size(max = 120) String name, @NotNull JsonNode definition,
            @NotBlank @jakarta.validation.constraints.Pattern(regexp = "MANUAL|SCHEDULE|WEBHOOK|EVENT") String triggerType,
            @Size(max = 100) String cron, @Size(max = 80) String eventName, @Min(0) @Max(10) Integer retryMax,
            @Min(1) @Max(86400) Integer retryBackoffSeconds, Boolean enabled) {}

    static final Set<String> STEP_TYPES = Set.of("http", "delay", "log", "notify", "db", "event");
    static final Set<String> HTTP_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Pattern EVENT_NAME = Pattern.compile("^[a-z0-9_.\\-]{1,80}$");
    private final JdbcTemplate jdbc;
    private final ProjectAccess access;
    private final AuditService audit;
    private final ObjectMapper mapper;

    public WorkflowService(JdbcTemplate jdbc, ProjectAccess access, AuditService audit, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.mapper = mapper;
    }

    private static final String COLS = "id, name, definition, trigger_type AS \"triggerType\", cron, event_name AS \"eventName\", retry_max AS \"retryMax\", retry_backoff_seconds AS \"retryBackoffSeconds\", enabled, next_run_at AS \"nextRunAt\", (webhook_token_hash IS NOT NULL) AS \"hasWebhookToken\", created_at AS \"createdAt\", updated_at AS \"updatedAt\"";

    public static void validateDefinition(JsonNode def) {
        JsonNode steps = def.path("steps");
        if (!steps.isArray()) throw ApiException.badRequest("INVALID_DEFINITION", "definition.steps must be an array");
        if (steps.size() > 50) throw ApiException.badRequest("INVALID_DEFINITION", "A workflow can have at most 50 steps");
        int i = 0;
        for (JsonNode s : steps) {
            String type = s.path("type").asText("");
            String at = "step " + i;
            if (!STEP_TYPES.contains(type)) throw ApiException.badRequest("INVALID_DEFINITION", at + ": unknown type '" + type + "'");
            switch (type) {
                case "http" -> {
                    if (s.path("url").asText("").isBlank()) throw ApiException.badRequest("INVALID_DEFINITION", at + ": url is required");
                    if (!HTTP_METHODS.contains(s.path("method").asText("GET").toUpperCase(Locale.ROOT))) throw ApiException.badRequest("INVALID_DEFINITION", at + ": invalid method");
                }
                case "delay" -> {
                    int sec = s.path("seconds").asInt(-1);
                    if (sec < 0 || sec > 60) throw ApiException.badRequest("INVALID_DEFINITION", at + ": seconds must be 0..60");
                }
                case "log" -> { if (s.path("message").asText("").isBlank()) throw ApiException.badRequest("INVALID_DEFINITION", at + ": message is required"); }
                case "notify" -> {
                    if (s.path("channel").asText("").isBlank() || s.path("to").asText("").isBlank()) throw ApiException.badRequest("INVALID_DEFINITION", at + ": channel and to are required");
                }
                case "db" -> { if (s.path("operation").asText("").isBlank()) throw ApiException.badRequest("INVALID_DEFINITION", at + ": operation is required"); }
                case "event" -> { if (!EVENT_NAME.matcher(s.path("name").asText("")).matches()) throw ApiException.badRequest("INVALID_DEFINITION", at + ": invalid event name"); }
                default -> { }
            }
            i++;
        }
    }

    static ZonedDateTime nextRun(String cron, ZonedDateTime after) {
        if (cron == null || !CronExpression.isValidExpression(cron)) throw ApiException.badRequest("INVALID_CRON", "Invalid cron expression (Spring 6-field: sec min hour day month weekday)");
        CronExpression e = CronExpression.parse(cron);
        ZonedDateTime n1 = e.next(after);
        ZonedDateTime n2 = n1 == null ? null : e.next(n1);
        if (n1 == null) throw ApiException.badRequest("INVALID_CRON", "Cron expression never fires");
        if (n2 != null && java.time.Duration.between(n1, n2).getSeconds() < 60) throw ApiException.badRequest("INVALID_CRON", "Minimum schedule interval is 1 minute");
        return n1;
    }

    private void validate(WorkflowRequest r) {
        validateDefinition(r.definition());
        if (r.triggerType().equals("SCHEDULE")) nextRun(r.cron(), ZonedDateTime.now(ZoneOffset.UTC));
        if (r.triggerType().equals("EVENT") && (r.eventName() == null || !EVENT_NAME.matcher(r.eventName()).matches())) throw ApiException.badRequest("INVALID_EVENT", "eventName is required for EVENT triggers");
    }

    @Transactional
    public Map<String, Object> create(UUID orgId, UUID projectId, UUID uid, WorkflowRequest r) throws Exception {
        access.require(orgId, projectId, uid, Role.DEVELOPER);
        validate(r);
        UUID id = UUID.randomUUID();
        String token = r.triggerType().equals("WEBHOOK") ? "whk_" + Tokens.random(24) : null;
        java.sql.Timestamp next = r.triggerType().equals("SCHEDULE") ? java.sql.Timestamp.from(nextRun(r.cron(), ZonedDateTime.now(ZoneOffset.UTC)).toInstant()) : null;
        jdbc.update("""
                INSERT INTO workflows (id, organization_id, project_id, name, definition, trigger_type, cron, event_name, webhook_token_hash, retry_max, retry_backoff_seconds, enabled, next_run_at)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id, orgId, projectId, r.name().trim(), mapper.writeValueAsString(r.definition()), r.triggerType(), r.cron(), r.eventName(),
                token == null ? null : Tokens.sha256Hex(token), r.retryMax() == null ? 0 : r.retryMax(), r.retryBackoffSeconds() == null ? 30 : r.retryBackoffSeconds(),
                r.enabled() == null || r.enabled(), next);
        audit.record(orgId, uid, "workflow.create", "workflow", id.toString(), Map.of());
        Map<String, Object> out = new LinkedHashMap<>(get(orgId, projectId, id));
        if (token != null) { out.put("webhookToken", token); out.put("webhookPath", "/public/hooks/workflows/" + id + "/" + token); }
        return out;
    }

    public List<Map<String, Object>> list(UUID orgId, UUID projectId, UUID uid) {
        access.require(orgId, projectId, uid, Role.VIEWER);
        return Rows.list(jdbc, "SELECT " + COLS + " FROM workflows WHERE organization_id = ? AND project_id = ? ORDER BY name", orgId, projectId);
    }

    private Map<String, Object> get(UUID orgId, UUID projectId, UUID id) {
        return Rows.oneOr404(jdbc, "Workflow", "SELECT " + COLS + " FROM workflows WHERE id = ? AND organization_id = ? AND project_id = ?", id, orgId, projectId);
    }

    public Map<String, Object> get(UUID orgId, UUID projectId, UUID uid, UUID id) {
        access.require(orgId, projectId, uid, Role.VIEWER);
        return get(orgId, projectId, id);
    }

    @Transactional
    public Map<String, Object> update(UUID orgId, UUID projectId, UUID uid, UUID id, WorkflowRequest r) throws Exception {
        access.require(orgId, projectId, uid, Role.DEVELOPER);
        validate(r);
        get(orgId, projectId, id);
        java.sql.Timestamp next = r.triggerType().equals("SCHEDULE") ? java.sql.Timestamp.from(nextRun(r.cron(), ZonedDateTime.now(ZoneOffset.UTC)).toInstant()) : null;
        jdbc.update("""
                UPDATE workflows SET name = ?, definition = ?::jsonb, trigger_type = ?, cron = ?, event_name = ?, retry_max = ?, retry_backoff_seconds = ?, enabled = ?, next_run_at = ?, updated_at = now(),
                webhook_token_hash = CASE WHEN ? = 'WEBHOOK' THEN webhook_token_hash ELSE NULL END
                WHERE id = ? AND organization_id = ? AND project_id = ?""",
                r.name().trim(), mapper.writeValueAsString(r.definition()), r.triggerType(), r.cron(), r.eventName(), r.retryMax() == null ? 0 : r.retryMax(),
                r.retryBackoffSeconds() == null ? 30 : r.retryBackoffSeconds(), r.enabled() == null || r.enabled(), next, r.triggerType(), id, orgId, projectId);
        audit.record(orgId, uid, "workflow.update", "workflow", id.toString(), Map.of());
        return get(orgId, projectId, id);
    }

    @Transactional
    public void delete(UUID orgId, UUID projectId, UUID uid, UUID id) {
        access.require(orgId, projectId, uid, Role.DEVELOPER);
        if (jdbc.update("DELETE FROM workflows WHERE id = ? AND organization_id = ? AND project_id = ?", id, orgId, projectId) == 0) throw ApiException.notFound("Workflow");
        audit.record(orgId, uid, "workflow.delete", "workflow", id.toString(), Map.of());
    }

    public Map<String, Object> rotateWebhookToken(UUID orgId, UUID projectId, UUID uid, UUID id) {
        access.require(orgId, projectId, uid, Role.DEVELOPER);
        Map<String, Object> w = get(orgId, projectId, id);
        if (!"WEBHOOK".equals(w.get("triggerType"))) throw ApiException.badRequest("NOT_WEBHOOK", "Workflow trigger type is not WEBHOOK");
        String token = "whk_" + Tokens.random(24);
        jdbc.update("UPDATE workflows SET webhook_token_hash = ? WHERE id = ?", Tokens.sha256Hex(token), id);
        return Map.of("webhookToken", token, "webhookPath", "/public/hooks/workflows/" + id + "/" + token);
    }

    /** Queue an execution. Refuses to pile up more than 100 pending runs per workflow. Returns null when throttled. */
    public UUID enqueue(UUID orgId, UUID workflowId, String source, JsonNode payload) {
        Integer queued = jdbc.queryForObject("SELECT count(*) FROM workflow_executions WHERE workflow_id = ? AND status = 'QUEUED'", Integer.class, workflowId);
        if (queued != null && queued >= 100) return null;
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workflow_executions (id, organization_id, workflow_id, trigger_source, trigger_payload) VALUES (?, ?, ?, ?, ?::jsonb)", id, orgId, workflowId, source, payload == null ? "{}" : payload.toString());
        return id;
    }

    public Map<String, Object> run(UUID orgId, UUID projectId, UUID uid, UUID id, JsonNode payload) {
        access.require(orgId, projectId, uid, Role.DEVELOPER);
        return runUnchecked(orgId, projectId, id, "manual", payload);
    }

    /** Callers have already authorized (org, project). */
    public Map<String, Object> runUnchecked(UUID orgId, UUID projectId, UUID id, String source, JsonNode payload) {
        Map<String, Object> w = get(orgId, projectId, id);
        if (!Boolean.TRUE.equals(w.get("enabled"))) throw ApiException.conflict("WORKFLOW_DISABLED", "Workflow is disabled");
        UUID exec = enqueue(orgId, id, source, payload);
        if (exec == null) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "QUEUE_FULL", "Too many pending executions for this workflow");
        return Map.of("executionId", exec, "status", "QUEUED");
    }

    public List<Map<String, Object>> executions(UUID orgId, UUID projectId, UUID uid, UUID id) {
        access.require(orgId, projectId, uid, Role.VIEWER);
        get(orgId, projectId, id);
        return Rows.list(jdbc, "SELECT id, status, attempt, trigger_source AS \"triggerSource\", error, created_at AS \"createdAt\", started_at AS \"startedAt\", finished_at AS \"finishedAt\" FROM workflow_executions WHERE organization_id = ? AND workflow_id = ? ORDER BY created_at DESC LIMIT 100", orgId, id);
    }

    public Map<String, Object> execution(UUID orgId, UUID projectId, UUID uid, UUID execId) {
        access.require(orgId, projectId, uid, Role.VIEWER);
        Map<String, Object> e = Rows.oneOr404(jdbc, "Execution", """
                SELECT x.id, x.status, x.attempt, x.trigger_source AS "triggerSource", x.trigger_payload AS "triggerPayload", x.error, x.created_at AS "createdAt", x.started_at AS "startedAt", x.finished_at AS "finishedAt"
                FROM workflow_executions x JOIN workflows w ON w.id = x.workflow_id AND w.organization_id = x.organization_id
                WHERE x.id = ? AND x.organization_id = ? AND w.project_id = ?""", execId, orgId, projectId);
        Map<String, Object> out = new LinkedHashMap<>(e);
        out.put("steps", Rows.list(jdbc, "SELECT step_index AS \"index\", step_type AS \"type\", status, output, duration_ms AS \"durationMs\", created_at AS \"createdAt\" FROM workflow_step_logs WHERE execution_id = ? ORDER BY id", execId));
        return out;
    }

    /** Public webhook trigger. Constant-time token comparison; unknown ids and wrong tokens are indistinguishable (404). */
    public Map<String, Object> triggerByWebhook(UUID workflowId, String token, JsonNode payload) {
        Map<String, Object> w = Rows.one(jdbc, "SELECT organization_id AS \"orgId\", project_id AS \"projectId\", webhook_token_hash AS hash, enabled FROM workflows WHERE id = ? AND trigger_type = 'WEBHOOK'", workflowId);
        if (w == null || w.get("hash") == null || !MessageDigest.isEqual(((String) w.get("hash")).getBytes(StandardCharsets.UTF_8), Tokens.sha256Hex(token).getBytes(StandardCharsets.UTF_8)))
            throw ApiException.notFound("Workflow");
        if (!Boolean.TRUE.equals(w.get("enabled"))) throw ApiException.conflict("WORKFLOW_DISABLED", "Workflow is disabled");
        ObjectNode ctx = mapper.createObjectNode();
        ctx.set("body", payload == null ? mapper.createObjectNode() : payload);
        UUID exec = enqueue((UUID) w.get("orgId"), workflowId, "webhook", ctx);
        if (exec == null) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "QUEUE_FULL", "Too many pending executions");
        return Map.of("executionId", exec, "status", "QUEUED");
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 15_000)
    @Transactional
    public void pollSchedules() {
        List<Map<String, Object>> due = jdbc.queryForList("SELECT id, organization_id, cron FROM workflows WHERE trigger_type = 'SCHEDULE' AND enabled AND next_run_at <= now() ORDER BY next_run_at LIMIT 50 FOR UPDATE SKIP LOCKED");
        for (Map<String, Object> w : due) {
            UUID id = (UUID) w.get("id");
            ZonedDateTime next = nextRun((String) w.get("cron"), ZonedDateTime.now(ZoneOffset.UTC));
            jdbc.update("UPDATE workflows SET next_run_at = ? WHERE id = ?", java.sql.Timestamp.from(next.toInstant()), id);
            enqueue((UUID) w.get("organization_id"), id, "schedule", mapper.createObjectNode());
        }
    }

    @org.springframework.context.event.EventListener
    public void onEvent(PlatformEvent e) {
        if (e.projectId() == null) return;
        int depth = e.payload() != null && e.payload().get("_depth") instanceof Number n ? n.intValue() : 0;
        if (depth >= 3) return;   // loop guard: workflow -> event -> workflow ...
        List<Map<String, Object>> ws = jdbc.queryForList("SELECT id, organization_id FROM workflows WHERE project_id = ? AND trigger_type = 'EVENT' AND enabled AND event_name = ?", e.projectId(), e.name());
        for (Map<String, Object> w : ws) {
            Map<String, Object> payload = new HashMap<>(e.payload() == null ? Map.of() : e.payload());
            payload.put("_depth", depth + 1);
            enqueue((UUID) w.get("organization_id"), (UUID) w.get("id"), "event", mapper.valueToTree(Map.of("event", e.name(), "payload", payload, "_depth", depth + 1)));
        }
    }
}
