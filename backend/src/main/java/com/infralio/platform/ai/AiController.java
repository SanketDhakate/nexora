package com.infralio.platform.ai;

import com.infralio.platform.ai.AiService.*;
import com.infralio.platform.common.*;
import com.infralio.platform.gateway.*;
import com.infralio.platform.observability.ObservabilityService;
import com.infralio.platform.router.RouterService;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class AiController {
    private final AiService ai;
    private final ObservabilityService obs;
    private final RouterService router;
    private final JdbcTemplate jdbc;
    private final ProjectAccess access;

    public AiController(AiService ai, ObservabilityService obs, RouterService router, JdbcTemplate jdbc, ProjectAccess access) { this.ai = ai; this.obs = obs; this.router = router; this.jdbc = jdbc; this.access = access; }
    private static final String P = "/api/v1/orgs/{orgId}/projects/{projectId}/ai";

    @GetMapping(P + "/providers") public List<Map<String, Object>> providers(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return ai.providers(orgId, projectId, CurrentUser.id(a)); }
    @PostMapping(P + "/providers") @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody ProviderRequest r, Authentication a) { return ai.createProvider(orgId, projectId, CurrentUser.id(a), r); }
    @DeleteMapping(P + "/providers/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { ai.deleteProvider(orgId, projectId, CurrentUser.id(a), id); }
    @GetMapping(P + "/usage") public Map<String, Object> usage(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return ai.usageSummary(orgId, projectId, CurrentUser.id(a)); }
    @GetMapping(P + "/collections") public List<Map<String, Object>> collections(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return ai.collections(orgId, projectId, CurrentUser.id(a)); }
    @DeleteMapping(P + "/collections/{name}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCollection(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable String name, Authentication a) { ai.deleteCollection(orgId, projectId, CurrentUser.id(a), name); }

    /** Console playground: DEVELOPER+ may call the gateway through their own session. */
    @PostMapping(P + "/chat")
    public Map<String, Object> playground(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody ChatRequest r, Authentication a) {
        access.require(orgId, projectId, CurrentUser.id(a), com.infralio.platform.org.Role.DEVELOPER);
        return ai.chat(orgId, projectId, r);
    }

    @GetMapping(P + "/recommendations")
    public List<Map<String, Object>> recommendations(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) {
        UUID uid = CurrentUser.id(a);
        Map<String, Object> metrics = obs.metricsFor(orgId, projectId, uid, 24);
        List<Map<String, Object>> rules = Rows.list(jdbc, "SELECT id, name, cache_ttl_seconds AS \"cacheTtlSeconds\", fallback_connection_id AS \"fallbackConnectionId\" FROM routing_rules WHERE organization_id = ? AND project_id = ? AND enabled", orgId, projectId);
        Map<UUID, Map<String, Object>> st = router.statsSnapshot(rules.stream().map(r -> (UUID) r.get("id")).toList());
        rules.forEach(r -> r.put("stats", st.get((UUID) r.get("id"))));
        return ai.recommendations(orgId, projectId, uid, metrics, rules);
    }

    // ---- data plane ----
    @PostMapping("/data/v1/ai/chat")
    public Map<String, Object> chat(@Valid @RequestBody ChatRequest r, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) { p.require("ai:invoke"); return ai.chat(p.orgId(), p.projectId(), r); }

    @PostMapping("/data/v1/ai/embeddings")
    public Map<String, Object> embed(@Valid @RequestBody EmbedRequest r, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) { p.require("ai:invoke"); return ai.embed(p.orgId(), p.projectId(), r); }

    @PostMapping("/data/v1/ai/documents")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> ingest(@Valid @RequestBody IngestRequest r, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) { p.require("ai:invoke"); return ai.ingest(p.orgId(), p.projectId(), r); }

    @PostMapping("/data/v1/ai/documents/query")
    public Map<String, Object> query(@Valid @RequestBody QueryRequest r, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) { p.require("ai:invoke"); return ai.query(p.orgId(), p.projectId(), r); }
}
