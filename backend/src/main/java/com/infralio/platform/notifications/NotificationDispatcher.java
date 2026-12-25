package com.infralio.platform.notifications;

import com.infralio.platform.common.InfralioProperties;
import com.infralio.platform.common.PlatformEvent;
import com.infralio.platform.identity.MailPort;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Lease-based queue worker: rows are claimed with FOR UPDATE SKIP LOCKED + a 2-minute lease, so several nodes can run it safely. */
@Component
public class NotificationDispatcher {
    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);
    static final int MAX_ATTEMPTS = 5;
    private final JdbcTemplate jdbc;
    private final MailPort mail;
    private final InfralioProperties props;
    private final ApplicationEventPublisher events;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public NotificationDispatcher(JdbcTemplate jdbc, MailPort mail, InfralioProperties props, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.props = props;
        this.events = events;
    }

    /** Exponential backoff: 30s, 60s, 120s, 240s. */
    static long backoffSeconds(int attemptsSoFar) { return 30L * (1L << Math.max(0, attemptsSoFar - 1)); }

    @Scheduled(fixedDelay = 3000)
    public void dispatch() {
        List<Map<String, Object>> due = jdbc.queryForList("""
                UPDATE notification_deliveries SET next_attempt_at = now() + interval '2 minutes', attempts = attempts + 1
                WHERE id IN (SELECT id FROM notification_deliveries WHERE status = 'QUEUED' AND next_attempt_at <= now()
                             ORDER BY next_attempt_at LIMIT 20 FOR UPDATE SKIP LOCKED)
                RETURNING id, organization_id, project_id, channel, recipient, subject, body, attempts""");
        for (Map<String, Object> d : due) {
            UUID id = (UUID) d.get("id");
            int attempts = ((Number) d.get("attempts")).intValue();
            try {
                send((String) d.get("channel"), (String) d.get("recipient"), (String) d.get("subject"), (String) d.get("body"));
                jdbc.update("UPDATE notification_deliveries SET status = 'SENT', sent_at = now(), last_error = NULL WHERE id = ?", id);
                emit(d, "notification.sent");
            } catch (Permanent e) {
                jdbc.update("UPDATE notification_deliveries SET status = 'FAILED', last_error = ? WHERE id = ?", trunc(e.getMessage()), id);
                emit(d, "notification.failed");
            } catch (Exception e) {
                if (attempts >= MAX_ATTEMPTS) {
                    jdbc.update("UPDATE notification_deliveries SET status = 'FAILED', last_error = ? WHERE id = ?", trunc(e.getMessage()), id);
                    emit(d, "notification.failed");
                } else {
                    jdbc.update("UPDATE notification_deliveries SET next_attempt_at = now() + (? * interval '1 second'), last_error = ? WHERE id = ?", backoffSeconds(attempts), trunc(e.getMessage()), id);
                }
                log.debug("notification {} attempt {} failed: {}", id, attempts, e.getMessage());
            }
        }
    }

    private void emit(Map<String, Object> d, String name) {
        UUID project = (UUID) d.get("project_id");
        if (project != null) events.publishEvent(new PlatformEvent((UUID) d.get("organization_id"), project, name, Map.of("id", d.get("id").toString(), "channel", d.get("channel"))));
    }

    static final class Permanent extends RuntimeException { Permanent(String m) { super(m); } }

    private void send(String channel, String to, String subject, String body) throws Exception {
        switch (channel) {
            case "EMAIL" -> mail.send(to, subject == null ? "(no subject)" : subject, body);
            case "SMS" -> {
                InfralioProperties.Sms s = props.sms();
                if (s.url().isBlank() || s.accountSid().isBlank()) throw new Permanent("SMS provider is not configured");
                String form = "To=" + enc(to) + "&From=" + enc(s.from()) + "&Body=" + enc(body);
                String basic = Base64.getEncoder().encodeToString((s.accountSid() + ":" + s.authToken()).getBytes(StandardCharsets.UTF_8));
                post(s.url(), form, "application/x-www-form-urlencoded", "Basic " + basic);
            }
            case "PUSH" -> {
                String url = props.push().webhookUrl();
                if (url.isBlank()) throw new Permanent("Push provider webhook is not configured");
                String json = "{\"to\":" + quote(to) + ",\"title\":" + quote(subject == null ? "" : subject) + ",\"body\":" + quote(body) + "}";
                post(url, json, "application/json", null);
            }
            default -> throw new Permanent("Unknown channel " + channel);
        }
    }

    private void post(String url, String body, String contentType, String auth) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofString(body));
        if (auth != null) b.header("Authorization", auth);
        HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() >= 500 || res.statusCode() == 429) throw new IllegalStateException("provider returned " + res.statusCode());
        if (res.statusCode() >= 400) throw new Permanent("provider rejected the message (" + res.statusCode() + ")");
    }

    private static String enc(String v) { return URLEncoder.encode(v == null ? "" : v, StandardCharsets.UTF_8); }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); }
            }
        }
        return sb.append('"').toString();
    }

    private static String trunc(String s) { return s == null ? "error" : s.substring(0, Math.min(s.length(), 480)); }
}
