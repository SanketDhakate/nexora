package com.infralio.platform.notifications;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.MembershipService;
import com.infralio.platform.org.Role;
import jakarta.validation.constraints.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class NotificationService {
    public record TemplateRequest(@NotBlank @Size(max = 120) String name, @NotBlank @jakarta.validation.constraints.Pattern(regexp = "EMAIL|SMS|PUSH") String channel,
                                  @Size(max = 300) String subject, @NotBlank @Size(max = 20000) String body) {}
    public record SendRequest(@NotBlank @jakarta.validation.constraints.Pattern(regexp = "EMAIL|SMS|PUSH") String channel, @NotBlank @Size(max = 300) String to, String template,
                              @Size(max = 300) String subject, @Size(max = 20000) String body, Map<String, String> vars) {}

    private static final Pattern VAR = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.]{1,60})\\s*}}");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]{1,255}$");
    private static final Pattern PHONE = Pattern.compile("^\\+[1-9][0-9]{6,14}$");
    private final JdbcTemplate jdbc;
    private final MembershipService membership;
    private final ProjectAccess access;
    private final AuditService audit;

    public NotificationService(JdbcTemplate jdbc, MembershipService membership, ProjectAccess access, AuditService audit) {
        this.jdbc = jdbc;
        this.membership = membership;
        this.access = access;
        this.audit = audit;
    }

    /** {{var}} substitution; unknown variables render empty. No code execution, no HTML interpretation. */
    public static String render(String template, Map<String, String> vars) {
        if (template == null) return null;
        Matcher m = VAR.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(vars == null ? "" : vars.getOrDefault(m.group(1), "")));
        m.appendTail(sb);
        return sb.toString();
    }

    private static final String TPL = "id, name, channel, subject, body, created_at AS \"createdAt\"";

    public List<Map<String, Object>> templates(UUID orgId, UUID userId) {
        membership.require(orgId, userId, Role.VIEWER);
        return Rows.list(jdbc, "SELECT " + TPL + " FROM notification_templates WHERE organization_id = ? ORDER BY name", orgId);
    }

    public Map<String, Object> createTemplate(UUID orgId, UUID userId, TemplateRequest r) {
        membership.require(orgId, userId, Role.DEVELOPER);
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO notification_templates (id, organization_id, name, channel, subject, body) VALUES (?, ?, ?, ?, ?, ?)", id, orgId, r.name().trim(), r.channel(), r.subject(), r.body());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("NAME_TAKEN", "A template with this name already exists");
        }
        audit.record(orgId, userId, "notification.template_create", "notification_template", id.toString(), Map.of());
        return Rows.one(jdbc, "SELECT " + TPL + " FROM notification_templates WHERE id = ?", id);
    }

    public void deleteTemplate(UUID orgId, UUID userId, UUID id) {
        membership.require(orgId, userId, Role.DEVELOPER);
        if (jdbc.update("DELETE FROM notification_templates WHERE id = ? AND organization_id = ?", id, orgId) == 0) throw ApiException.notFound("Template");
    }

    /** Queues a delivery; the dispatcher sends it with retries. Used by console, data plane and workflow steps. */
    public UUID enqueue(UUID orgId, UUID projectId, SendRequest r) {
        String subject = r.subject(), body = r.body();
        String channel = r.channel();
        if (r.template() != null && !r.template().isBlank()) {
            Map<String, Object> t = Rows.one(jdbc, "SELECT channel, subject, body FROM notification_templates WHERE organization_id = ? AND name = ?", orgId, r.template());
            if (t == null) throw ApiException.notFound("Template");
            if (!channel.equals(t.get("channel"))) throw ApiException.badRequest("CHANNEL_MISMATCH", "Template channel is " + t.get("channel"));
            subject = (String) t.get("subject");
            body = (String) t.get("body");
        }
        if (body == null || body.isBlank()) throw ApiException.badRequest("BODY_REQUIRED", "body or template is required");
        subject = render(subject, r.vars());
        body = render(body, r.vars());
        switch (channel) {
            case "EMAIL" -> { if (!EMAIL.matcher(r.to()).matches()) throw ApiException.badRequest("INVALID_RECIPIENT", "Invalid email address"); }
            case "SMS" -> { if (!PHONE.matcher(r.to()).matches()) throw ApiException.badRequest("INVALID_RECIPIENT", "Phone must be E.164, e.g. +14155550123"); }
            default -> { }
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO notification_deliveries (id, organization_id, project_id, channel, recipient, subject, body) VALUES (?, ?, ?, ?, ?, ?, ?)", id, orgId, projectId, channel, r.to(), subject, body);
        return id;
    }

    public Map<String, Object> sendFromConsole(UUID orgId, UUID projectId, UUID userId, SendRequest r) {
        access.require(orgId, projectId, userId, Role.DEVELOPER);
        UUID id = enqueue(orgId, projectId, r);
        audit.record(orgId, userId, "notification.send", "notification_delivery", id.toString(), Map.of("channel", r.channel()));
        return Map.of("id", id, "status", "QUEUED");
    }

    public List<Map<String, Object>> deliveries(UUID orgId, UUID userId) {
        membership.require(orgId, userId, Role.VIEWER);
        return Rows.list(jdbc, "SELECT id, channel, recipient, subject, status, attempts, last_error AS \"lastError\", created_at AS \"createdAt\", sent_at AS \"sentAt\" FROM notification_deliveries WHERE organization_id = ? ORDER BY created_at DESC LIMIT 200", orgId);
    }
}
