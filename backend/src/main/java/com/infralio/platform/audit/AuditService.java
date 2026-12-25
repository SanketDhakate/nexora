package com.infralio.platform.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Append-only audit trail (also enforced by a DB trigger). Never put secrets in metadata. */
@Service
public class AuditService {
    public record AuditEntry(long id, UUID actorUserId, String action, String targetType, String targetId,
                             String ipAddress, String metadata, java.time.Instant createdAt) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public AuditService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public void record(UUID orgId, UUID actorUserId, String action, String targetType, String targetId, Map<String, ?> metadata) {
        String json;
        try {
            json = mapper.writeValueAsString(metadata == null ? Map.of() : metadata);
        } catch (JsonProcessingException e) {
            json = "{}";
        }
        jdbc.update("""
                INSERT INTO audit_logs (organization_id, actor_user_id, action, target_type, target_id, ip_address, metadata)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)""",
                orgId, actorUserId, action, targetType, targetId, clientIp(), json);
    }

    public List<AuditEntry> recent(UUID orgId, int limit) {
        return jdbc.query("""
                SELECT id, actor_user_id, action, target_type, target_id, ip_address, metadata::text AS metadata, created_at
                FROM audit_logs WHERE organization_id = ? ORDER BY created_at DESC, id DESC LIMIT ?""",
                (rs, i) -> new AuditEntry(rs.getLong("id"), rs.getObject("actor_user_id", UUID.class), rs.getString("action"),
                        rs.getString("target_type"), rs.getString("target_id"), rs.getString("ip_address"),
                        rs.getString("metadata"), rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant()),
                orgId, Math.min(Math.max(limit, 1), 200));
    }

    private static String clientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) {
            HttpServletRequest r = a.getRequest();
            return r.getRemoteAddr();
        }
        return null;
    }
}
