package com.infralio.platform.databases;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infralio.platform.common.ApiException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** OpenSearch / Elasticsearch-compatible REST adapter (search, index, delete-by-query). */
@Component
public class OpenSearchAdapter implements DatabaseAdapter {
    private static final Pattern INDEX = Pattern.compile("^[a-z0-9][a-z0-9_.-]{0,254}$");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;

    public OpenSearchAdapter(ObjectMapper mapper) { this.mapper = mapper; }

    @Override public Set<Engine> engines() { return Set.of(Engine.OPENSEARCH); }
    @Override public void evict(UUID id) { /* stateless */ }

    private JsonNode call(ConnectionSpec s, String method, String path, String body, int timeoutMs) {
        String scheme = "disable".equals(s.sslMode()) ? "http" : "https";
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(scheme + "://" + s.host() + ":" + s.port() + path))
                .timeout(Duration.ofMillis(timeoutMs)).header("Content-Type", "application/json");
        if (s.username() != null && !s.username().isBlank())
            b.header("Authorization", "Basic " + Base64.getEncoder().encodeToString((s.username() + ":" + s.password()).getBytes(StandardCharsets.UTF_8)));
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        try {
            HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() >= 500) throw new ConnectivityException("OpenSearch error " + res.statusCode(), null);
            if (res.statusCode() >= 400) throw ApiException.badRequest("DB_ERROR", "OpenSearch rejected the request (" + res.statusCode() + ")");
            return mapper.readTree(res.body());
        } catch (HttpTimeoutException e) {
            throw new ConnectivityException("OpenSearch timed out", e);
        } catch (IOException e) {
            throw new ConnectivityException("OpenSearch unreachable: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ConnectivityException("Interrupted", e);
        }
    }

    @Override public void ping(ConnectionSpec s, int timeoutMs) { call(s, "GET", "/", null, timeoutMs); }

    private ObjectNode query(Map<String, Object> filter) {
        ObjectNode q = mapper.createObjectNode();
        if (filter == null || filter.isEmpty()) { q.putObject("match_all"); return q; }
        ArrayNode must = q.putObject("bool").putArray("filter");
        filter.forEach((k, v) -> must.addObject().putObject("term").set(k, mapper.valueToTree(v)));
        return q;
    }

    @Override
    public Object execute(ConnectionSpec s, DbRequest r, int timeoutMs) {
        String idx = r.target();
        if (idx == null || !INDEX.matcher(idx).matches()) throw ApiException.badRequest("INVALID_IDENTIFIER", "Invalid index name");
        try {
            switch (r.op()) {
                case SELECT -> {
                    ObjectNode body = mapper.createObjectNode();
                    body.set("query", query(r.filter()));
                    body.put("size", r.rowLimit());
                    JsonNode res = call(s, "POST", "/" + idx + "/_search", mapper.writeValueAsString(body), timeoutMs);
                    List<Object> out = new ArrayList<>();
                    for (JsonNode h : res.path("hits").path("hits")) {
                        Map<String, Object> m = new LinkedHashMap<>(mapper.convertValue(h.path("_source"), Map.class));
                        m.put("_id", h.path("_id").asText());
                        out.add(m);
                    }
                    return out;
                }
                case RAW_READ -> {
                    return mapper.convertValue(call(s, "POST", "/" + idx + "/_search", r.statement() == null ? "{}" : r.statement(), timeoutMs), Object.class);
                }
                case INSERT -> {
                    if (r.values() == null || r.values().isEmpty()) throw ApiException.badRequest("VALUES_REQUIRED", "values are required");
                    JsonNode res = call(s, "POST", "/" + idx + "/_doc", mapper.writeValueAsString(r.values()), timeoutMs);
                    return Map.of("id", res.path("_id").asText(), "result", res.path("result").asText());
                }
                case DELETE -> {
                    if (r.filter() == null || r.filter().isEmpty()) throw ApiException.badRequest("FILTER_REQUIRED", "A non-empty filter is required for UPDATE/DELETE");
                    ObjectNode body = mapper.createObjectNode();
                    body.set("query", query(r.filter()));
                    JsonNode res = call(s, "POST", "/" + idx + "/_delete_by_query", mapper.writeValueAsString(body), timeoutMs);
                    return Map.of("deleted", res.path("deleted").asLong());
                }
                default -> throw ApiException.badRequest("UNSUPPORTED_OPERATION", "OpenSearch supports SELECT, RAW_READ, INSERT and DELETE");
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw ApiException.badRequest("INVALID_REQUEST", "Could not serialize request");
        }
    }
}
