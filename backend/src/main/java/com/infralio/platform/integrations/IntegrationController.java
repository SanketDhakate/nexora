package com.infralio.platform.integrations;

import com.infralio.platform.common.CurrentUser;
import com.infralio.platform.integrations.IntegrationService.IntegrationRequest;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/orgs/{orgId}/integrations")
public class IntegrationController {
    private final IntegrationService svc;
    public IntegrationController(IntegrationService svc) { this.svc = svc; }

    @GetMapping public List<Map<String, Object>> list(@PathVariable UUID orgId, Authentication a) { return svc.list(orgId, CurrentUser.id(a)); }

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable UUID orgId, @Valid @RequestBody IntegrationRequest r, Authentication a) throws Exception { return svc.create(orgId, CurrentUser.id(a), r); }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID orgId, @PathVariable UUID id, Authentication a) { svc.delete(orgId, CurrentUser.id(a), id); }

    @PostMapping("/{id}/test")
    public Map<String, Object> test(@PathVariable UUID orgId, @PathVariable UUID id, Authentication a) throws Exception { return svc.test(orgId, CurrentUser.id(a), id); }

    @GetMapping("/{id}/repos")
    public List<String> repos(@PathVariable UUID orgId, @PathVariable UUID id, Authentication a) throws Exception { return svc.repos(orgId, CurrentUser.id(a), id); }
}
