package com.infralio.platform.gateway;

import com.infralio.platform.common.ApiException;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;

public record ApiPrincipal(UUID orgId, UUID projectId, UUID keyId, Set<String> scopes) {
    public void require(String scope) {
        if (!scopes.contains(scope))
            throw new ApiException(HttpStatus.FORBIDDEN, "INSUFFICIENT_SCOPE", "API key lacks required scope: " + scope);
    }
}
