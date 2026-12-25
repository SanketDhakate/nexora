package com.infralio.platform.secrets;

import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.gateway.*;
import com.infralio.platform.secrets.SecretsService.SecretRequest;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class SecretsController {
    private final SecretsService svc;
    public SecretsController(SecretsService svc) { this.svc = svc; }
    private static final String B = "/api/v1/orgs/{orgId}/projects/{projectId}/secrets";

    @GetMapping(B)
    public List<Map<String, Object>> list(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return svc.list(orgId, projectId, CurrentUser.id(a)); }

    @PutMapping(B)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void put(@PathVariable UUID orgId, @PathVariable UUID projectId, @Valid @RequestBody SecretRequest r, Authentication a) { svc.put(orgId, projectId, CurrentUser.id(a), r); }

    @DeleteMapping(B + "/{name}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable String name, Authentication a) { svc.delete(orgId, projectId, CurrentUser.id(a), name); }

    @GetMapping("/data/v1/secrets/{name}")
    public Map<String, String> read(@PathVariable String name, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) {
        p.require("secrets:read");
        return Map.of("name", name, "value", svc.read(p.orgId(), p.projectId(), name));
    }
}
