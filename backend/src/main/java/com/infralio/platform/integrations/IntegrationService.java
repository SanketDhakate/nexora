package com.infralio.platform.integrations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.MembershipService;
import com.infralio.platform.org.Role;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Git provider connections (GitHub, GitLab). Access tokens are AES-GCM encrypted and never returned. */
@Service
public class IntegrationService {
    public record IntegrationRequest(@NotBlank @jakarta.validation.constraints.Pattern(regexp = "GITHUB|GITLAB") String provider, @NotBlank @Size(max = 120) String displayName,
                                     @NotBlank @Size(max = 500) String token, @Size(max = 200) String baseUrl, @Size(max = 200) String repo, @Size(max = 100) String workflow, @Size(max = 100) String ref) {}
    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final MembershipService membership;
    private final AuditService audit;
    private final HostGuard hostGuard;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public IntegrationService(JdbcTemplate jdbc, CryptoService crypto, MembershipService membership, AuditService audit, HostGuard hostGuard, ObjectMapper mapper) {
        this.jdbc = jdbc; this.crypto = crypto; this.membership = membership; this.audit = audit; this.hostGuard = hostGuard; this.mapper = mapper;
    }

    private static byte[] aad(UUID id) { return ("integration:" + id).getBytes(StandardCharsets.UTF_8); }
    private static final String COLS = "id, provider, display_name AS \"displayName\", config, created_at AS \"createdAt\"";

    public List<Map<String, Object>> list(UUID org, UUID uid) {
        membership.require(org, uid, Role.DEVELOPER);
        return Rows.list(jdbc, "SELECT " + COLS + " FROM integrations WHERE organization_id = ? ORDER BY display_name", org);
    }

    public Map<String, Object> create(UUID org, UUID uid, IntegrationRequest r) throws Exception {
        membership.require(org, uid, Role.ADMIN);
        String base = r.provider().equals("GITLAB") ? (r.baseUrl() == null || r.baseUrl().isBlank() ? "https://gitlab.com" : r.baseUrl().replaceAll("/+$", "")) : "https://api.github.com";
        hostGuard.checkUrl(base);
        if (r.repo() == null || r.repo().isBlank()) throw ApiException.badRequest("REPO_REQUIRED", "repo is required (owner/name for GitHub, project id or path for GitLab)");
        if (r.provider().equals("GITHUB") && !r.repo().matches("[A-Za-z0-9_.\\-]+/[A-Za-z0-9_.\\-]+")) throw ApiException.badRequest("INVALID_REPO", "GitHub repo must be owner/name");
        UUID id = UUID.randomUUID();
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("baseUrl", base); cfg.put("repo", r.repo()); cfg.put("workflow", r.workflow() == null ? "deploy.yml" : r.workflow()); cfg.put("ref", r.ref() == null ? "main" : r.ref());
        jdbc.update("INSERT INTO integrations (id, organization_id, provider, display_name, config, secret_enc) VALUES (?, ?, ?, ?, ?::jsonb, ?)",
                id, org, r.provider(), r.displayName().trim(), mapper.writeValueAsString(cfg), crypto.encrypt(r.token().getBytes(StandardCharsets.UTF_8), aad(id)));
        audit.record(org, uid, "integration.create", "integration", id.toString(), Map.of("provider", r.provider()));
        return Rows.one(jdbc, "SELECT " + COLS + " FROM integrations WHERE id = ?", id);
    }

    public void delete(UUID org, UUID uid, UUID id) {
        membership.require(org, uid, Role.ADMIN);
        if (jdbc.update("DELETE FROM integrations WHERE id = ? AND organization_id = ?", id, org) == 0) throw ApiException.notFound("Integration");
        audit.record(org, uid, "integration.delete", "integration", id.toString(), Map.of());
    }

    record Loaded(String provider, JsonNode cfg, String token) {}

    Loaded load(UUID org, UUID id) throws Exception {
        Map<String, Object> row = Rows.oneOr404(jdbc, "Integration", "SELECT provider, config, secret_enc AS \"secretEnc\" FROM integrations WHERE id = ? AND organization_id = ?", id, org);
        String token = new String(crypto.decrypt((byte[]) row.get("secretEnc"), aad(id)), StandardCharsets.UTF_8);
        return new Loaded((String) row.get("provider"), (JsonNode) row.get("config"), token);
    }

    private HttpRequest.Builder req(Loaded l, String url) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("Accept", "application/json").header("User-Agent", "infralio");
        return l.provider().equals("GITHUB") ? b.header("Authorization", "Bearer " + l.token()).header("X-GitHub-Api-Version", "2022-11-28") : b.header("PRIVATE-TOKEN", l.token());
    }

    private static String gitlabProject(String repo) { return URLEncoder.encode(repo, StandardCharsets.UTF_8); }

    /** Checks that the stored token can see the configured repository. */
    public Map<String, Object> test(UUID org, UUID uid, UUID id) throws Exception {
        membership.require(org, uid, Role.DEVELOPER);
        Loaded l = load(org, id);
        String base = l.cfg().path("baseUrl").asText();
        hostGuard.checkUrl(base);
        String url = l.provider().equals("GITHUB") ? base + "/repos/" + l.cfg().path("repo").asText() : base + "/api/v4/projects/" + gitlabProject(l.cfg().path("repo").asText());
        HttpResponse<String> r = http.send(req(l, url).GET().build(), HttpResponse.BodyHandlers.ofString());
        return r.statusCode() == 200 ? Map.of("ok", true) : Map.of("ok", false, "error", "Provider returned HTTP " + r.statusCode());
    }

    /** Repositories visible to the token (first page only). */
    public List<String> repos(UUID org, UUID uid, UUID id) throws Exception {
        membership.require(org, uid, Role.DEVELOPER);
        Loaded l = load(org, id);
        String base = l.cfg().path("baseUrl").asText();
        hostGuard.checkUrl(base);
        String url = l.provider().equals("GITHUB") ? base + "/user/repos?per_page=50&sort=pushed" : base + "/api/v4/projects?membership=true&per_page=50&order_by=last_activity_at";
        HttpResponse<String> r = http.send(req(l, url).GET().build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) throw ApiException.badRequest("PROVIDER_ERROR", "Provider returned HTTP " + r.statusCode());
        List<String> out = new ArrayList<>();
        for (JsonNode n : mapper.readTree(r.body())) out.add(n.path(l.provider().equals("GITHUB") ? "full_name" : "path_with_namespace").asText());
        return out;
    }

    /** Triggers the configured CI workflow/pipeline with deployment details. Returns null on success, else an error message. */
    public String dispatch(UUID org, UUID integrationId, String ref, Map<String, String> inputs) {
        try {
            Loaded l = load(org, integrationId);
            String base = l.cfg().path("baseUrl").asText();
            hostGuard.checkUrl(base);
            String useRef = ref != null && !ref.isBlank() ? ref : l.cfg().path("ref").asText("main");
            HttpRequest request;
            if (l.provider().equals("GITHUB")) {
                String body = mapper.writeValueAsString(Map.of("ref", useRef, "inputs", inputs));
                request = req(l, base + "/repos/" + l.cfg().path("repo").asText() + "/actions/workflows/" + l.cfg().path("workflow").asText() + "/dispatches")
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
            } else {
                List<Map<String, String>> vars = new ArrayList<>();
                inputs.forEach((k, v) -> vars.add(Map.of("key", k.toUpperCase(Locale.ROOT), "value", v)));
                String body = mapper.writeValueAsString(Map.of("ref", useRef, "variables", vars));
                request = req(l, base + "/api/v4/projects/" + gitlabProject(l.cfg().path("repo").asText()) + "/pipeline")
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
            }
            HttpResponse<Void> r = http.send(request, HttpResponse.BodyHandlers.discarding());
            return r.statusCode() / 100 == 2 ? null : "Provider returned HTTP " + r.statusCode();
        } catch (Exception e) {
            return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
    }
}
