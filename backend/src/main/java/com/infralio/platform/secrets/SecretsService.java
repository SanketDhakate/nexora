package com.infralio.platform.secrets;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.Role;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Encrypted per-project secrets (AES-GCM, AAD binds ciphertext to project+name). Values are write-only in the console; read at runtime with an API key scoped secrets:read. */
@Service
public class SecretsService {
    public record SecretRequest(@NotBlank @jakarta.validation.constraints.Pattern(regexp = "^[A-Z][A-Z0-9_]{0,99}$", message = "UPPER_SNAKE_CASE") String name, @NotBlank @Size(max = 8192) String value) {}
    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final ProjectAccess access;
    private final AuditService audit;

    public SecretsService(JdbcTemplate jdbc, CryptoService crypto, ProjectAccess access, AuditService audit) { this.jdbc = jdbc; this.crypto = crypto; this.access = access; this.audit = audit; }

    private static byte[] aad(UUID project, String name) { return ("secret:" + project + ":" + name).getBytes(StandardCharsets.UTF_8); }

    public List<Map<String, Object>> list(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.DEVELOPER);
        return Rows.list(jdbc, "SELECT name, created_at AS \"createdAt\", updated_at AS \"updatedAt\" FROM project_secrets WHERE organization_id = ? AND project_id = ? ORDER BY name", org, project);
    }

    public void put(UUID org, UUID project, UUID uid, SecretRequest r) {
        access.require(org, project, uid, Role.ADMIN);
        byte[] enc = crypto.encrypt(r.value().getBytes(StandardCharsets.UTF_8), aad(project, r.name()));
        jdbc.update("""
                INSERT INTO project_secrets (organization_id, project_id, name, value_enc, created_by) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (project_id, name) DO UPDATE SET value_enc = EXCLUDED.value_enc, updated_at = now()""", org, project, r.name(), enc, uid);
        audit.record(org, uid, "secret.put", "secret", r.name(), Map.of());
    }

    public void delete(UUID org, UUID project, UUID uid, String name) {
        access.require(org, project, uid, Role.ADMIN);
        if (jdbc.update("DELETE FROM project_secrets WHERE organization_id = ? AND project_id = ? AND name = ?", org, project, name) == 0) throw ApiException.notFound("Secret");
        audit.record(org, uid, "secret.delete", "secret", name, Map.of());
    }

    /** Data-plane read. Callers must already hold secrets:read for (org, project). */
    public String read(UUID org, UUID project, String name) {
        byte[] enc = jdbc.query("SELECT value_enc FROM project_secrets WHERE organization_id = ? AND project_id = ? AND name = ?", rs -> rs.next() ? rs.getBytes(1) : null, org, project, name);
        if (enc == null) throw ApiException.notFound("Secret");
        return new String(crypto.decrypt(enc, aad(project, name)), StandardCharsets.UTF_8);
    }
}
