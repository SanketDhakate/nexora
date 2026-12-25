package com.infralio.platform.apikey;

import com.infralio.platform.apikey.ApiKeyService.*;
import com.infralio.platform.common.CurrentUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/orgs/{orgId}/projects/{projectId}/api-keys")
public class ApiKeyController {
    private final ApiKeyService service;

    public ApiKeyController(ApiKeyService service) { this.service = service; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiKeyCreated create(@PathVariable UUID orgId, @PathVariable UUID projectId,
                                @Valid @RequestBody CreateApiKeyRequest req, Authentication auth) {
        return service.create(orgId, projectId, CurrentUser.id(auth), req);
    }

    @GetMapping
    public List<ApiKeyView> list(@PathVariable UUID orgId, @PathVariable UUID projectId, Authentication auth) {
        return service.list(orgId, projectId, CurrentUser.id(auth));
    }

    @DeleteMapping("/{keyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID orgId, @PathVariable UUID projectId, @PathVariable UUID keyId, Authentication auth) {
        service.revoke(orgId, projectId, keyId, CurrentUser.id(auth));
    }
}
