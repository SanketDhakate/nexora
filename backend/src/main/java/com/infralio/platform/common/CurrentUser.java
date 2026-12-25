package com.infralio.platform.common;

import java.util.UUID;
import org.springframework.security.core.Authentication;

public final class CurrentUser {
    private CurrentUser() {}

    /** Authenticated user id (JWT subject). Endpoints behind the security chain always have one. */
    public static UUID id(Authentication auth) {
        if (auth == null) throw ApiException.unauthorized("Authentication required");
        return UUID.fromString(auth.getName());
    }
}
