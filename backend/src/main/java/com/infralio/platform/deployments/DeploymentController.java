package com.infralio.platform.deployments;

import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.deployments.DeploymentService.*;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class DeploymentController {
    public record DomainRequest(String hostname, UUID environmentId) {}
    private final DeploymentService svc;
    public DeploymentController(DeploymentService svc) { this.svc = svc; }
    private static final String P = "/api/v1/orgs/{orgId}/projects/{projectId}";

    @GetMapping(P + "/environments") public List<Map<String, Object>> envs(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return svc.environments(orgId, projectId, CurrentUser.id(a)); }
    @GetMapping(P + "/deployments") public List<Map<String, Object>> list(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return svc.list(orgId, projectId, CurrentUser.id(a)); }
    @GetMapping(P + "/deployments/{id}") public Map<String, Object> get(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.get(orgId, projectId, CurrentUser.id(a), id); }

    @PostMapping(P + "/deployments") @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> deploy(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody DeployRequest r, Authentication a) { return svc.deploy(orgId, projectId, CurrentUser.id(a), r); }

    @PostMapping(P + "/deployments/{id}/rollback") @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> rollback(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.rollback(orgId, projectId, CurrentUser.id(a), id); }

    @PostMapping("/public/deployments/{id}/callback/{token}")
    public Map<String, Object> callback(@PathVariable UUID id, @PathVariable String token, @Valid @RequestBody CallbackRequest r) { return svc.callback(id, token, r); }

    @GetMapping(P + "/domains") public List<Map<String, Object>> domains(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return svc.domains(orgId, projectId, CurrentUser.id(a)); }
    @PostMapping(P + "/domains") @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> addDomain(@PathVariable UUID orgId, @PathVariable UUID projectId, @RequestBody DomainRequest r, Authentication a) { return svc.addDomain(orgId, projectId, CurrentUser.id(a), r.hostname(), r.environmentId()); }
    @PostMapping(P + "/domains/{id}/verify") public Map<String, Object> verify(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { return svc.verifyDomain(orgId, projectId, CurrentUser.id(a), id); }
    @DeleteMapping(P + "/domains/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDomain(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { svc.deleteDomain(orgId, projectId, CurrentUser.id(a), id); }
}
