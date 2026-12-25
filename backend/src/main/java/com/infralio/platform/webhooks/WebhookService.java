package com.infralio.platform.webhooks;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.Role;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.stereotype.Service;

@Service
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/projects/{projectId}/webhooks")
public class WebhookService {
    public record CreateRequest(@NotBlank @Size(max = 500) String url, List<String> events) {}
    static final int MAX_ATTEMPTS = 6;
    private final JdbcTemplate jdbc;
    private final ProjectAccess access;
    private final CryptoService crypto;
    private final HostGuard hostGuard;
    private final AuditService audit;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public WebhookService(JdbcTemplate jdbc, ProjectAccess access, CryptoService crypto, HostGuard hostGuard, AuditService audit, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.access = access;
        this.crypto = crypto;
        this.hostGuard = hostGuard;
        this.audit = audit;
        this.mapper = mapper;
    }

    private static final String COLS = "id, url, events, enabled, created_at AS \"createdAt\"";

    @GetMapping
    public List<Map<String, Object>> list(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), Role.DEVELOPER);
        return Rows.list(jdbc, "SELECT " + COLS + " FROM webhook_endpoints WHERE organization_id = ? AND project_id = ? ORDER BY created_at DESC", orgId, projectId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestBody @jakarta.validation.Valid CreateRequest req, Authentication a) throws Exception {
        UUID uid = CurrentUser.id(a);
        access.require(orgId, projectId, uid, Role.ADMIN);
        hostGuard.checkUrl(req.url());
        UUID id = UUID.randomUUID();
        String secret = "whsec_" + Tokens.random(24);
        List<String> events = req.events() == null || req.events().isEmpty() ? List.of("*") : req.events();
        jdbc.update("INSERT INTO webhook_endpoints (id, organization_id, project_id, url, secret_enc, events) VALUES (?, ?, ?, ?, ?, ?::jsonb)",
                id, orgId, projectId, req.url(), crypto.encrypt(secret.getBytes(StandardCharsets.UTF_8), id.toString().getBytes(StandardCharsets.UTF_8)), mapper.writeValueAsString(events));
        audit.record(orgId, uid, "webhook.create", "webhook_endpoint", id.toString(), Map.of());
        Map<String, Object> out = new LinkedHashMap<>(Rows.one(jdbc, "SELECT " + COLS + " FROM webhook_endpoints WHERE id = ?", id));
        out.put("secret", secret);   // shown once
        return out;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), Role.ADMIN);
        if (jdbc.update("DELETE FROM webhook_endpoints WHERE id = ? AND organization_id = ? AND project_id = ?", id, orgId, projectId) == 0) throw ApiException.notFound("Webhook");
    }

    @GetMapping("/{id}/deliveries")
    public List<Map<String, Object>> deliveries(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), Role.DEVELOPER);
        return Rows.list(jdbc, """
                SELECT d.id, d.event_type AS "eventType", d.status, d.attempts, d.last_status_code AS "lastStatusCode", d.last_error AS "lastError", d.created_at AS "createdAt"
                FROM webhook_deliveries d JOIN webhook_endpoints e ON e.id = d.endpoint_id
                WHERE e.id = ? AND e.organization_id = ? AND e.project_id = ? ORDER BY d.created_at DESC LIMIT 100""", id, orgId, projectId);
    }

    @PostMapping("/{id}/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void test(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) throws Exception {
        access.require(orgId, projectId, CurrentUser.id(a), Role.ADMIN);
        Rows.oneOr404(jdbc, "Webhook", "SELECT 1 FROM webhook_endpoints WHERE id = ? AND organization_id = ? AND project_id = ?", id, orgId, projectId);
        jdbc.update("INSERT INTO webhook_deliveries (organization_id, endpoint_id, event_type, payload) VALUES (?, ?, 'webhook.test', ?::jsonb)", orgId, id,
                mapper.writeValueAsString(Map.of("event", "webhook.test", "projectId", projectId.toString(), "data", Map.of("ok", true))));
    }

    @EventListener
    public void onEvent(PlatformEvent e) throws Exception {
        if (e.projectId() == null) return;
        String payload = mapper.writeValueAsString(Map.of("event", e.name(), "projectId", e.projectId().toString(), "data", e.payload()));
        jdbc.update("""
                INSERT INTO webhook_deliveries (organization_id, endpoint_id, event_type, payload)
                SELECT organization_id, id, ?, ?::jsonb FROM webhook_endpoints
                WHERE project_id = ? AND enabled AND (events @> '["*"]'::jsonb OR events @> to_jsonb(?::text))""",
                e.name(), payload, e.projectId(), "[\"" + e.name().replace("\"", "") + "\"]");
    }

    @Scheduled(fixedDelay = 3000)
    public void deliver() {
        List<Map<String, Object>> due = jdbc.queryForList("""
                UPDATE webhook_deliveries SET next_attempt_at = now() + interval '2 minutes', attempts = attempts + 1
                WHERE id IN (SELECT id FROM webhook_deliveries WHERE status = 'PENDING' AND next_attempt_at <= now() ORDER BY next_attempt_at LIMIT 20 FOR UPDATE SKIP LOCKED)
                RETURNING id, endpoint_id, event_type, payload::text AS payload, attempts""");
        for (Map<String, Object> d : due) {
            UUID id = (UUID) d.get("id");
            int attempts = ((Number) d.get("attempts")).intValue();
            Integer status = null;
            String error = null;
            try {
                Map<String, Object> ep = jdbc.queryForMap("SELECT url, secret_enc FROM webhook_endpoints WHERE id = ?", d.get("endpoint_id"));
                String secret = new String(crypto.decrypt((byte[]) ep.get("secret_enc"), d.get("endpoint_id").toString().getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
                URI uri = hostGuard.checkUrl((String) ep.get("url"));   // re-checked at send time
                String body = (String) d.get("payload");
                long ts = System.currentTimeMillis() / 1000;
                HttpResponse<Void> res = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                        .header("User-Agent", "Infralio-Webhooks/1").header("X-Infralio-Event", (String) d.get("event_type")).header("X-Infralio-Delivery", id.toString())
                        .header("X-Infralio-Signature", WebhookSigner.header(secret, ts, body)).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding());
                status = res.statusCode();
                if (status < 200 || status >= 300) error = "endpoint returned " + status;
            } catch (Exception ex) {
                error = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            }
            if (error == null) jdbc.update("UPDATE webhook_deliveries SET status = 'DELIVERED', last_status_code = ?, last_error = NULL WHERE id = ?", status, id);
            else if (attempts >= MAX_ATTEMPTS) jdbc.update("UPDATE webhook_deliveries SET status = 'FAILED', last_status_code = ?, last_error = ? WHERE id = ?", status, trunc(error), id);
            else jdbc.update("UPDATE webhook_deliveries SET next_attempt_at = now() + (? * interval '1 second'), last_status_code = ?, last_error = ? WHERE id = ?", 30L * (1L << (attempts - 1)), status, trunc(error), id);
        }
    }

    private static String trunc(String s) { return s.substring(0, Math.min(s.length(), 480)); }
}
