package com.infralio.platform.storage;

import com.infralio.platform.common.*;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class StorageService {
    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9._\\-/]{1,512}$");
    private final JdbcTemplate jdbc;
    private final ObjectStore store;
    private final UsageService usage;
    private final ApplicationEventPublisher events;
    private final byte[] signingKey;
    private final String publicUrl;

    public StorageService(JdbcTemplate jdbc, ObjectStore store, UsageService usage, ApplicationEventPublisher events, InfralioProperties props) {
        this.jdbc = jdbc;
        this.store = store;
        this.usage = usage;
        this.events = events;
        this.publicUrl = props.publicUrl().replaceAll("/+$", "");
        this.signingKey = hmac(props.jwt().secret().getBytes(StandardCharsets.UTF_8), "infralio-storage-url-v1");   // key separation from JWT signing
    }

    public static String validateKey(String key) {
        if (key == null || !KEY.matcher(key).matches() || key.startsWith("/") || key.contains("..") || key.contains("//"))
            throw ApiException.badRequest("INVALID_KEY", "Object key must be 1-512 chars of [A-Za-z0-9._-/], no '..' and no leading slash");
        return key;
    }

    private static String blobKey(UUID project, String objectKey) { return project + "/" + Tokens.sha256Hex(objectKey); }

    public Map<String, Object> upload(UUID orgId, UUID projectId, String key, InputStream in, long declaredSize, String contentType) {
        validateKey(key);
        long quota = jdbc.query("SELECT quota_storage_bytes FROM subscriptions WHERE organization_id = ? AND status = 'ACTIVE'", rs -> rs.next() ? rs.getLong(1) : 0L, orgId);
        Long used = jdbc.queryForObject("SELECT COALESCE(sum(size_bytes), 0) FROM storage_objects WHERE organization_id = ? AND NOT (project_id = ? AND object_key = ?)", Long.class, orgId, projectId, key);
        if (used != null && declaredSize >= 0 && used + declaredSize > quota)
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "QUOTA_EXCEEDED", "Storage quota exceeded");
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long[] count = {0};
            InputStream counting = new java.io.FilterInputStream(new DigestInputStream(in, md)) {
                @Override public int read() throws IOException { int b = super.read(); if (b >= 0) count[0]++; return b; }
                @Override public int read(byte[] b, int off, int len) throws IOException { int n = super.read(b, off, len); if (n > 0) count[0] += n; return n; }
            };
            store.put(blobKey(projectId, key), counting, declaredSize);
            String sha = java.util.HexFormat.of().formatHex(md.digest());
            if (used != null && used + count[0] > quota) {
                store.delete(blobKey(projectId, key));
                throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "QUOTA_EXCEEDED", "Storage quota exceeded");
            }
            jdbc.update("""
                    INSERT INTO storage_objects (organization_id, project_id, object_key, size_bytes, content_type, sha256) VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (project_id, object_key) DO UPDATE SET size_bytes = EXCLUDED.size_bytes, content_type = EXCLUDED.content_type, sha256 = EXCLUDED.sha256, created_at = now()""",
                    orgId, projectId, key, count[0], contentType, sha);
            refreshUsage(orgId, projectId);
            events.publishEvent(new PlatformEvent(orgId, projectId, "storage.object.created", Map.of("key", key, "size", count[0])));
            return Map.of("key", key, "size", count[0], "sha256", sha, "contentType", contentType == null ? "" : contentType);
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "STORAGE_ERROR", "Storage backend failure");
        }
    }

    private void refreshUsage(UUID orgId, UUID projectId) {
        Long total = jdbc.queryForObject("SELECT COALESCE(sum(size_bytes), 0) FROM storage_objects WHERE organization_id = ? AND project_id = ?", Long.class, orgId, projectId);
        usage.set(orgId, projectId, "storage_bytes", total == null ? 0 : total);
    }

    public List<Map<String, Object>> list(UUID orgId, UUID projectId, String prefix) {
        String p = prefix == null ? "" : prefix;
        return Rows.list(jdbc, "SELECT object_key AS key, size_bytes AS \"size\", content_type AS \"contentType\", sha256, created_at AS \"createdAt\" FROM storage_objects WHERE organization_id = ? AND project_id = ? AND starts_with(object_key, ?) ORDER BY object_key LIMIT 500", orgId, projectId, p);
    }

    public record Download(InputStream stream, long size, String contentType, String key) {}

    public Download download(UUID orgId, UUID projectId, String key) {
        validateKey(key);
        Map<String, Object> m = Rows.oneOr404(jdbc, "Object", "SELECT size_bytes AS \"size\", content_type AS \"contentType\" FROM storage_objects WHERE organization_id = ? AND project_id = ? AND object_key = ?", orgId, projectId, key);
        try {
            return new Download(store.get(blobKey(projectId, key)), ((Number) m.get("size")).longValue(), (String) m.get("contentType"), key);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "STORAGE_ERROR", "Storage backend failure");
        }
    }

    public void delete(UUID orgId, UUID projectId, String key) {
        validateKey(key);
        int n = jdbc.update("DELETE FROM storage_objects WHERE organization_id = ? AND project_id = ? AND object_key = ?", orgId, projectId, key);
        if (n == 0) throw ApiException.notFound("Object");
        try { store.delete(blobKey(projectId, key)); } catch (IOException e) { /* row is gone; orphan blob is harmless and swept by ops */ }
        refreshUsage(orgId, projectId);
    }

    // ---- signed URLs: HMAC(project|key|exp), verified without a DB lookup of any credential ----

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    String signature(UUID project, String key, long exp) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(signingKey, project + "|" + key + "|" + exp));
    }

    public Map<String, Object> signedUrl(UUID orgId, UUID projectId, String key, int ttlSeconds) {
        validateKey(key);
        if (ttlSeconds < 1 || ttlSeconds > 7 * 86400) throw ApiException.badRequest("INVALID_TTL", "expiresInSeconds must be 1..604800");
        Rows.oneOr404(jdbc, "Object", "SELECT 1 FROM storage_objects WHERE organization_id = ? AND project_id = ? AND object_key = ?", orgId, projectId, key);
        long exp = Instant.now().getEpochSecond() + ttlSeconds;
        String url = publicUrl + "/public/storage/" + projectId + "?key=" + java.net.URLEncoder.encode(key, StandardCharsets.UTF_8) + "&exp=" + exp + "&sig=" + signature(projectId, key, exp);
        return Map.of("url", url, "expiresAt", Instant.ofEpochSecond(exp).toString());
    }

    public Download downloadSigned(UUID projectId, String key, long exp, String sig) {
        validateKey(key);
        if (exp < Instant.now().getEpochSecond() || sig == null
                || !MessageDigest.isEqual(signature(projectId, key, exp).getBytes(StandardCharsets.UTF_8), sig.getBytes(StandardCharsets.UTF_8)))
            throw new ApiException(HttpStatus.FORBIDDEN, "INVALID_SIGNATURE", "Signed URL is invalid or expired");
        UUID org = jdbc.query("SELECT organization_id FROM projects WHERE id = ?", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, projectId);
        if (org == null) throw ApiException.notFound("Object");
        return download(org, projectId, key);
    }
}
