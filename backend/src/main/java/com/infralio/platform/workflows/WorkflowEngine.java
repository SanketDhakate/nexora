package com.infralio.platform.workflows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infralio.platform.common.HostGuard;
import com.infralio.platform.common.PlatformEvent;
import com.infralio.platform.databases.DbRequest;
import com.infralio.platform.notifications.NotificationService;
import com.infralio.platform.router.RouterService;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Executes queued workflow runs. Semantics are at-least-once: a run orphaned by a crashed node (RUNNING > 10 min) is re-queued,
 * so side-effecting steps should be idempotent. Failed runs retry with exponential backoff up to the workflow's retry_max.
 */
@Component
public class WorkflowEngine {
    private static final Logger log = LoggerFactory.getLogger(WorkflowEngine.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final HostGuard hostGuard;
    private final NotificationService notifications;
    private final RouterService router;
    private final ApplicationEventPublisher events;
    private final ExecutorService pool = Executors.newFixedThreadPool(8);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public WorkflowEngine(JdbcTemplate jdbc, ObjectMapper mapper, HostGuard hostGuard, NotificationService notifications, RouterService router, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.hostGuard = hostGuard;
        this.notifications = notifications;
        this.router = router;
        this.events = events;
    }

    @PreDestroy void shutdown() { pool.shutdown(); }

    @Scheduled(fixedDelay = 1000)
    public void poll() {
        jdbc.update("UPDATE workflow_executions SET status = 'QUEUED' WHERE status = 'RUNNING' AND started_at < now() - interval '10 minutes'");
        List<Map<String, Object>> claimed = jdbc.queryForList("""
                UPDATE workflow_executions SET status = 'RUNNING', started_at = now()
                WHERE id IN (SELECT id FROM workflow_executions WHERE status = 'QUEUED' AND run_after <= now() ORDER BY run_after LIMIT 5 FOR UPDATE SKIP LOCKED)
                RETURNING id, organization_id, workflow_id, attempt, trigger_payload::text AS payload""");
        for (Map<String, Object> c : claimed) pool.submit(() -> {
            try { execute(c); } catch (Throwable t) { log.error("workflow engine crashed on {}", c.get("id"), t); }
        });
    }

    void execute(Map<String, Object> exec) throws Exception {
        UUID id = (UUID) exec.get("id"), orgId = (UUID) exec.get("organization_id"), wfId = (UUID) exec.get("workflow_id");
        int attempt = ((Number) exec.get("attempt")).intValue();
        Map<String, Object> wf = jdbc.queryForMap("SELECT project_id, definition::text AS definition, retry_max, retry_backoff_seconds FROM workflows WHERE id = ?", wfId);
        UUID projectId = (UUID) wf.get("project_id");
        JsonNode steps = mapper.readTree((String) wf.get("definition")).path("steps");
        JsonNode trigger = mapper.readTree((String) exec.get("payload"));
        ObjectNode ctx = mapper.createObjectNode();
        ctx.set("trigger", trigger);
        ObjectNode stepOut = ctx.putObject("steps");
        int i = 0;
        try {
            for (JsonNode step : steps) {
                long t0 = System.nanoTime();
                String type = step.path("type").asText();
                try {
                    JsonNode out = runStep(orgId, projectId, step, ctx);
                    stepOut.set(String.valueOf(i), out);
                    logStep(id, i, type, "SUCCEEDED", out.toString(), t0);
                } catch (Exception e) {
                    logStep(id, i, type, "FAILED", String.valueOf(e.getMessage()), t0);
                    throw e;
                }
                i++;
            }
            jdbc.update("UPDATE workflow_executions SET status = 'SUCCEEDED', finished_at = now(), error = NULL WHERE id = ?", id);
        } catch (Exception e) {
            String msg = "step " + i + ": " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            msg = msg.substring(0, Math.min(msg.length(), 900));
            int retryMax = ((Number) wf.get("retry_max")).intValue();
            if (attempt <= retryMax) {
                long backoff = ((Number) wf.get("retry_backoff_seconds")).longValue() * (1L << Math.min(attempt - 1, 10));
                jdbc.update("UPDATE workflow_executions SET status = 'QUEUED', attempt = attempt + 1, run_after = now() + (? * interval '1 second'), error = ? WHERE id = ?", backoff, msg, id);
            } else {
                jdbc.update("UPDATE workflow_executions SET status = 'FAILED', finished_at = now(), error = ? WHERE id = ?", msg, id);
                int depth = trigger.path("_depth").asInt(0);
                events.publishEvent(new PlatformEvent(orgId, projectId, "workflow.failed", Map.of("workflowId", wfId.toString(), "executionId", id.toString(), "error", msg, "_depth", depth)));
            }
        }
    }

    private void logStep(UUID execId, int idx, String type, String status, String output, long t0) {
        jdbc.update("INSERT INTO workflow_step_logs (execution_id, step_index, step_type, status, output, duration_ms) VALUES (?, ?, ?, ?, ?, ?)",
                execId, idx, type, status, output == null ? null : output.substring(0, Math.min(output.length(), 4000)), (int) ((System.nanoTime() - t0) / 1_000_000));
    }

    JsonNode runStep(UUID orgId, UUID projectId, JsonNode raw, JsonNode ctx) throws Exception {
        JsonNode step = Templates.renderTree(raw, ctx, mapper);
        switch (step.path("type").asText()) {
            case "log" -> { return mapper.createObjectNode().put("message", step.path("message").asText()); }
            case "delay" -> {
                Thread.sleep(Math.min(60, Math.max(0, step.path("seconds").asInt())) * 1000L);
                return mapper.createObjectNode().put("delayed", step.path("seconds").asInt());
            }
            case "http" -> {
                URI uri = hostGuard.checkUrl(step.path("url").asText());
                String method = step.path("method").asText("GET").toUpperCase(Locale.ROOT);
                HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15));
                step.path("headers").fields().forEachRemaining(h -> b.header(h.getKey(), h.getValue().asText()));
                String body = step.has("body") ? (step.get("body").isTextual() ? step.get("body").asText() : step.get("body").toString()) : null;
                b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
                HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
                String text = res.body() == null ? "" : res.body().substring(0, Math.min(res.body().length(), 2000));
                if (res.statusCode() >= 400) throw new IllegalStateException("HTTP " + res.statusCode());
                ObjectNode out = mapper.createObjectNode().put("status", res.statusCode());
                try { out.set("body", mapper.readTree(text)); } catch (Exception e) { out.put("body", text); }
                return out;
            }
            case "notify" -> {
                Map<String, String> vars = new HashMap<>();
                step.path("vars").fields().forEachRemaining(v -> vars.put(v.getKey(), v.getValue().asText()));
                UUID id = notifications.enqueue(orgId, projectId, new NotificationService.SendRequest(step.path("channel").asText().toUpperCase(Locale.ROOT), step.path("to").asText(),
                        step.hasNonNull("template") ? step.get("template").asText() : null, step.path("subject").asText(null), step.path("body").asText(null), vars));
                return mapper.createObjectNode().put("deliveryId", id.toString());
            }
            case "db" -> {
                DbRequest req = mapper.treeToValue(step, DbRequest.class);
                RouterService.Result r = router.execute(orgId, projectId, req);
                return mapper.createObjectNode().set("data", mapper.valueToTree(r.data()));
            }
            case "event" -> {
                Map<String, Object> payload = new HashMap<>(mapper.convertValue(step.path("payload"), Map.class));
                payload.put("_depth", ctx.path("trigger").path("_depth").asInt(0));
                events.publishEvent(new PlatformEvent(orgId, projectId, step.path("name").asText(), payload));
                return mapper.createObjectNode().put("emitted", step.path("name").asText());
            }
            default -> throw new IllegalStateException("Unknown step type");
        }
    }
}
