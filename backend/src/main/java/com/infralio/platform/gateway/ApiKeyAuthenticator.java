package com.infralio.platform.gateway;

import com.infralio.platform.common.Tokens;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Resolves a raw API key to a principal (hash lookup; rejects revoked/expired keys). Shared by the HTTP filter and the WebSocket handshake. */
@Component
public class ApiKeyAuthenticator {
    private final JdbcTemplate jdbc;

    public ApiKeyAuthenticator(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<ApiPrincipal> authenticate(String key) {
        if (key == null || !key.startsWith("nxk_") || key.length() > 200) return Optional.empty();
        List<Object[]> rows = jdbc.query("SELECT id, organization_id, project_id, scopes, expires_at, revoked_at FROM api_keys WHERE key_hash = ?",
                (rs, i) -> new Object[]{rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class), rs.getObject("project_id", UUID.class),
                        new HashSet<>(Arrays.asList((String[]) rs.getArray("scopes").getArray())), rs.getTimestamp("expires_at"), rs.getTimestamp("revoked_at")},
                Tokens.sha256Hex(key));
        if (rows.isEmpty()) return Optional.empty();
        Object[] r = rows.get(0);
        java.sql.Timestamp expires = (java.sql.Timestamp) r[4];
        if (r[5] != null || (expires != null && expires.toInstant().isBefore(Instant.now()))) return Optional.empty();
        @SuppressWarnings("unchecked") java.util.Set<String> scopes = (java.util.Set<String>) r[3];
        return Optional.of(new ApiPrincipal((UUID) r[1], (UUID) r[2], (UUID) r[0], scopes));
    }
}
