package com.infralio.platform.workflows;

import com.fasterxml.jackson.databind.JsonNode;
import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.gateway.ApiKeyAuthFilter;
import com.infralio.platform.gateway.ApiPrincipal;
import com.infralio.platform.workflows.WorkflowService.WorkflowRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class WorkflowController {
    private final WorkflowService svc;

    public WorkflowController(WorkflowService svc) { this.svc = svc; }

    private static final String B = "/api/v1/orgs/{orgId}/projects/{projectId}/workflows";

    @GetMapping(B)
    public List<Map<String, Object>> list(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return svc.list(orgId, projectId, CurrentUser.id(a)); }

    @PostMapping(B)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody WorkflowRequest r, Authentication a) throws Exception {
        return svc.create(orgId, projectId, CurrentUser.id(a), r);
    }

    @GetMapping(B + "/{id}")
    public Map<String, Object> get(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.get(orgId, projectId, CurrentUser.id(a), id); }

    @PutMapping(B + "/{id}")
    public Map<String, Object> update(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, @Valid @RequestBody WorkflowRequest r, Authentication a) throws Exception {
        return svc.update(orgId, projectId, CurrentUser.id(a), id, r);
    }

    @DeleteMapping(B + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { svc.delete(orgId, projectId, CurrentUser.id(a), id); }

    @PostMapping(B + "/{id}/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> run(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, @RequestBody(required = false) JsonNode payload, Authentication a) {
        return svc.run(orgId, projectId, CurrentUser.id(a), id, payload);
    }

    @PostMapping(B + "/{id}/webhook-token")
    public Map<String, Object> rotate(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.rotateWebhookToken(orgId, projectId, CurrentUser.id(a), id); }

    @GetMapping(B + "/{id}/executions")
    public List<Map<String, Object>> executions(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.executions(orgId, projectId, CurrentUser.id(a), id); }

    @GetMapping(B + "/executions/{execId}")
    public Map<String, Object> execution(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID execId, Authentication a) { return svc.execution(orgId, projectId, CurrentUser.id(a), execId); }

    @PostMapping("/public/hooks/workflows/{id}/{token}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> webhook(@PathVariable UUID id, @PathVariable String token, @RequestBody(required = false) JsonNode body) { return svc.triggerByWebhook(id, token, body); }

    @PostMapping("/data/v1/workflows/{id}/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> dataRun(@PathVariable UUID id, @RequestBody(required = false) JsonNode payload, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("workflows:trigger");
        return svc.runUnchecked(p.orgId(), p.projectId(), id, "api", payload);
    }
}
