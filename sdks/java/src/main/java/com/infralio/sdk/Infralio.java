package com.infralio.sdk;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Infralio Java SDK (JDK 17+ only; no third-party dependencies).
 * JSON responses are returned as Map / List / String / Long / Double / Boolean.
 */
public final class Infralio {
    private final String apiKey;
    private final String projectId;
    private final String baseUrl;
    private final Duration timeout;
    private final int retries;
    private final HttpClient http;

    public final Db db = new Db();
    public final Cache cache = new Cache();
    public final Storage storage = new Storage();
    public final Notifications notifications = new Notifications();
    public final Workflows workflows = new Workflows();
    public final Events events = new Events();
    public final Secrets secrets = new Secrets();
    public final Auth auth = new Auth();
    public final Ai ai = new Ai();

    public Infralio(String apiKey) { this(apiKey, "http://localhost:8080"); }

    public Infralio(String apiKey, String baseUrl) { this(apiKey, baseUrl, Duration.ofSeconds(30), 2); }

    public Infralio(String apiKey, String baseUrl, Duration timeout, int retries) { this(apiKey, null, baseUrl, timeout, retries); }

    public Infralio(String apiKey, String projectId, String baseUrl, Duration timeout, int retries) {
        if (apiKey == null || apiKey.isBlank()) throw new IllegalArgumentException("apiKey is required");
        this.apiKey = apiKey;
        this.projectId = projectId;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.timeout = timeout;
        this.retries = retries;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    public static Builder builder() { return new Builder(); }

    /** Project-scoped API keys already carry their project; {@code projectId} is kept for logging/multi-project callers and sent as the {@code X-Infralio-Project} header when set. */
    public static final class Builder {
        private String apiKey;
        private String projectId;
        private String baseUrl = "http://localhost:8080";
        private Duration timeout = Duration.ofSeconds(30);
        private int retries = 2;

        public Builder apiKey(String apiKey) { this.apiKey = apiKey; return this; }
        public Builder projectId(String projectId) { this.projectId = projectId; return this; }
        public Builder baseUrl(String baseUrl) { this.baseUrl = baseUrl; return this; }
        public Builder timeout(Duration timeout) { this.timeout = timeout; return this; }
        public Builder retries(int retries) { this.retries = retries; return this; }
        public Infralio build() { return new Infralio(apiKey, projectId, baseUrl, timeout, retries); }
    }

    /** Alias for {@link #db}, matching the brief's {@code infralio.database().table("users")} shape. */
    public Db database() { return db; }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) if (kv[i + 1] != null) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /** Core request. Retries GET/PUT/DELETE on network errors and 502/503, and any method on 429. */
    private byte[] send(String method, String path, String query, byte[] body, String contentType) {
        String url = baseUrl + path + (query == null || query.isEmpty() ? "" : "?" + query);
        boolean idempotent = method.equals("GET") || method.equals("PUT") || method.equals("DELETE");
        int attempt = 0;
        for (;;) {
            HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                    .header("Authorization", "Bearer " + apiKey).header("User-Agent", "infralio-java/0.1.0");
            if (projectId != null && !projectId.isBlank()) rb.header("X-Infralio-Project", projectId);
            if (body != null) rb.header("Content-Type", contentType);
            rb.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
            HttpResponse<byte[]> res;
            try {
                res = http.send(rb.build(), HttpResponse.BodyHandlers.ofByteArray());
            } catch (IOException e) {
                if (idempotent && attempt < retries) { sleep(backoff(attempt++)); continue; }
                throw new InfralioException(0, "NETWORK_ERROR", e.getClass().getSimpleName() + ": " + e.getMessage(), null);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InfralioException(0, "INTERRUPTED", "Interrupted", null);
            }
            int st = res.statusCode();
            if (st >= 200 && st < 300) return res.body();
            boolean retryable = (st == 502 || st == 503) ? idempotent : st == 429;
            if (retryable && attempt < retries) {
                long delay = res.headers().firstValue("Retry-After").map(v -> {
                    try { return Math.min((long) (Double.parseDouble(v) * 1000), 10_000L); } catch (NumberFormatException e) { return backoff(0); }
                }).orElse(backoff(attempt));
                attempt++;
                sleep(delay);
                continue;
            }
            String code = "HTTP_" + st;
            String detail = "HTTP " + st;
            Map<String, Object> fields = null;
            try {
                if (res.body().length > 0 && Json.parse(new String(res.body(), StandardCharsets.UTF_8)) instanceof Map<?, ?> err) {
                    if (err.get("code") instanceof String c) code = c;
                    if (err.get("detail") instanceof String d) detail = d;
                    if (err.get("errors") instanceof Map<?, ?> f) {
                        fields = new LinkedHashMap<>();
                        for (Map.Entry<?, ?> e : f.entrySet()) fields.put(String.valueOf(e.getKey()), e.getValue());
                    }
                }
            } catch (IllegalArgumentException ignored) { /* non-JSON error body */ }
            throw new InfralioException(st, code, detail, fields);
        }
    }

    private static long backoff(int n) { return Math.min(200L << n, 2000L); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private Object json(String method, String path, String query, Object body) {
        byte[] out = send(method, path, query, body == null ? null : Json.write(body).getBytes(StandardCharsets.UTF_8), "application/json");
        return out.length == 0 ? null : Json.parse(new String(out, StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> obj(String method, String path, String query, Object body) {
        return (Map<String, Object>) json(method, path, query, body);
    }

    /** Raw escape hatch for endpoints without a typed wrapper. */
    public Object request(String method, String path, Object jsonBody) { return json(method, path, null, jsonBody); }

    public final class Db {
        public Map<String, Object> query(Map<String, Object> request) { return obj("POST", "/data/v1/db/query", null, request); }
        public Map<String, Object> select(String target, Map<String, Object> filter, Integer limit) {
            return query(map("target", target, "operation", "SELECT", "filter", filter, "limit", limit));
        }
        public Map<String, Object> insert(String target, Map<String, Object> values) { return query(map("target", target, "operation", "INSERT", "values", values)); }
        public Map<String, Object> update(String target, Map<String, Object> filter, Map<String, Object> values) {
            return query(map("target", target, "operation", "UPDATE", "filter", filter, "values", values));
        }
        public Map<String, Object> delete(String target, Map<String, Object> filter) { return query(map("target", target, "operation", "DELETE", "filter", filter)); }
        public Map<String, Object> sql(String statement, List<Object> params) { return query(map("operation", "RAW_READ", "statement", statement, "params", params == null ? List.of() : params)); }
        public Map<String, Object> exec(String statement, List<Object> params) { return query(map("operation", "RAW_WRITE", "statement", statement, "params", params == null ? List.of() : params)); }

        /** Fluent per-table handle, matching the brief's {@code infralio.database().table("users")} shape. */
        public Table table(String name) { return new Table(name); }
    }

    public final class Table {
        private final String name;
        private Table(String name) { this.name = name; }
        public Map<String, Object> select(Map<String, Object> filter, Integer limit) { return db.select(name, filter, limit); }
        public Map<String, Object> select() { return select(null, null); }
        public Map<String, Object> insert(Map<String, Object> values) { return db.insert(name, values); }
        public Map<String, Object> update(Map<String, Object> filter, Map<String, Object> values) { return db.update(name, filter, values); }
        public Map<String, Object> delete(Map<String, Object> filter) { return db.delete(name, filter); }
    }

    public final class Cache {
        /** @return the value, or null if the key does not exist */
        public String get(String key) {
            try { return (String) obj("GET", "/data/v1/cache/" + enc(key), null, null).get("value"); }
            catch (InfralioException e) { if (e.status() == 404) return null; throw e; }
        }
        public void set(String key, String value, Integer ttlSeconds) { json("PUT", "/data/v1/cache/" + enc(key), null, map("value", value, "ttlSeconds", ttlSeconds)); }
        public void delete(String key) { json("DELETE", "/data/v1/cache/" + enc(key), null, null); }
    }

    public final class Storage {
        public Map<String, Object> upload(String key, byte[] data, String contentType) {
            String boundary = "infralio" + UUID.randomUUID().toString().replace("-", "");
            String name = key.substring(key.lastIndexOf('/') + 1);
            if (name.isEmpty()) name = "file";
            name = name.replace("\"", "").replace("\r", "").replace("\n", "");
            byte[] head = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + name + "\"\r\nContent-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
            byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
            byte[] all = new byte[head.length + data.length + tail.length];
            System.arraycopy(head, 0, all, 0, head.length);
            System.arraycopy(data, 0, all, head.length, data.length);
            System.arraycopy(tail, 0, all, head.length + data.length, tail.length);
            byte[] out = send("POST", "/data/v1/storage/objects", "key=" + enc(key), all, "multipart/form-data; boundary=" + boundary);
            return out.length == 0 ? null : castMap(Json.parse(new String(out, StandardCharsets.UTF_8)));
        }
        @SuppressWarnings("unchecked")
        public List<Object> list(String prefix) { return (List<Object>) json("GET", "/data/v1/storage/objects", prefix == null ? null : "prefix=" + enc(prefix), null); }
        public byte[] download(String key) { return send("GET", "/data/v1/storage/object", "key=" + enc(key), null, null); }
        public void delete(String key) { send("DELETE", "/data/v1/storage/object", "key=" + enc(key), null, null); }
        public Map<String, Object> signedUrl(String key, int expiresInSeconds) { return obj("POST", "/data/v1/storage/signed-url", null, map("key", key, "expiresInSeconds", expiresInSeconds)); }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) { return (Map<String, Object>) o; }

    public final class Notifications {
        public Map<String, Object> send(Map<String, Object> message) { return obj("POST", "/data/v1/notifications/send", null, message); }
    }

    public final class Workflows {
        public Map<String, Object> run(String workflowId, Map<String, Object> payload) { return obj("POST", "/data/v1/workflows/" + enc(workflowId) + "/run", null, payload == null ? Map.of() : payload); }
    }

    public final class Events {
        public Map<String, Object> publish(String name, Map<String, Object> payload) { return obj("POST", "/data/v1/events", null, map("name", name, "payload", payload == null ? Map.of() : payload)); }
    }

    public final class Secrets {
        public String get(String name) { return (String) obj("GET", "/data/v1/secrets/" + enc(name), null, null).get("value"); }
    }

    public final class Auth {
        public Map<String, Object> signUp(String email, String password, String displayName) { return obj("POST", "/data/v1/auth/signup", null, map("email", email, "password", password, "displayName", displayName)); }
        public Map<String, Object> signIn(String email, String password) { return obj("POST", "/data/v1/auth/signin", null, map("email", email, "password", password)); }
        public Map<String, Object> verify(String token) { return obj("POST", "/data/v1/auth/verify", null, map("token", token)); }
    }

    public final class Ai {
        public Map<String, Object> chat(List<Map<String, Object>> messages, String provider, String model) { return obj("POST", "/data/v1/ai/chat", null, map("messages", messages, "provider", provider, "model", model)); }
        public Map<String, Object> search(String query, String collection, Integer topK, boolean answer) { return obj("POST", "/data/v1/ai/documents/query", null, map("query", query, "collection", collection, "topK", topK, "answer", answer)); }
    }
}
