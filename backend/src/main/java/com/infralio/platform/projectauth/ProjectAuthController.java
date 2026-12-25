package com.infralio.platform.projectauth;

import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.gateway.*;
import com.infralio.platform.projectauth.ProjectAuthService.Credentials;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
public class ProjectAuthController {
    public record VerifyRequest(String token) {}
    private final ProjectAuthService svc;
    public ProjectAuthController(ProjectAuthService svc) { this.svc = svc; }

    @PostMapping("/data/v1/auth/signup")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> signUp(@Valid @RequestBody Credentials c, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) { p.require("auth:users"); return svc.signUp(p.orgId(), p.projectId(), c); }

    @PostMapping("/data/v1/auth/signin")
    public Map<String, Object> signIn(@Valid @RequestBody Credentials c, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) { p.require("auth:users"); return svc.signIn(p.orgId(), p.projectId(), c); }

    @PostMapping("/data/v1/auth/verify")
    public Map<String, Object> verify(@RequestBody VerifyRequest r, @RequestAttribute(ApiKeyAuthFilter.ATTR) ApiPrincipal p) { p.require("auth:users"); return svc.verify(p.projectId(), r.token() == null ? "" : r.token()); }

    private static final String B = "/api/v1/orgs/{orgId}/projects/{projectId}/auth-users";

    @GetMapping(B)
    public List<Map<String, Object>> list(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication a) { return svc.list(orgId, projectId, CurrentUser.id(a)); }

    @DeleteMapping(B + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID id, Authentication a) { svc.delete(orgId, projectId, CurrentUser.id(a), id); }
}
