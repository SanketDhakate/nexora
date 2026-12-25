package com.infralio.platform.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.Role;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * AI infrastructure: bring-your-own provider keys (encrypted), a normalized chat/embedding gateway with token accounting,
 * and a retrieval store. Vectors are ranked in-process over a bounded scan (5,000 chunks per query) — correct and simple;
 * swap to pgvector for larger corpora (see docs).
 */
@Service
public class AiService {
    public record ProviderRequest(@NotBlank @Size(max = 120) String name, @NotBlank @jakarta.validation.constraints.Pattern(regexp = "OPENAI_COMPATIBLE|ANTHROPIC") String kind,
                                  @NotBlank @Size(max = 300) String baseUrl, @Size(max = 500) String apiKey, @Size(max = 120) String chatModel, @Size(max = 120) String embeddingModel) {}
    public record Message(@NotBlank @jakarta.validation.constraints.Pattern(regexp = "system|user|assistant") String role, @NotBlank @Size(max = 100000) String content) {}
    public record ChatRequest(@NotEmpty @Size(max = 100) List<@jakarta.validation.Valid Message> messages, String provider, String model, @Min(1) @Max(32000) Integer maxTokens, @DecimalMin("0") @DecimalMax("2") Double temperature) {}
    public record EmbedRequest(@NotEmpty @Size(max = 64) List<@NotBlank @Size(max = 20000) String> input, String provider) {}
    public record IngestRequest(@Size(max = 80) String collection, @NotBlank @Size(max = 200000) String text, JsonNode metadata, String provider) {}
    public record QueryRequest(@Size(max = 80) String collection, @NotBlank @Size(max = 4000) String query, @Min(1) @Max(20) Integer topK, Boolean answer, String provider) {}

    static final int SCAN_LIMIT = 5000;
    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final ProjectAccess access;
    private final AuditService audit;
    private final HostGuard hostGuard;
    private final UsageService usage;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public AiService(JdbcTemplate jdbc, CryptoService crypto, ProjectAccess access, AuditService audit, HostGuard hostGuard, UsageService usage, ObjectMapper mapper) {
        this.jdbc = jdbc; this.crypto = crypto; this.access = access; this.audit = audit; this.hostGuard = hostGuard; this.usage = usage; this.mapper = mapper;
    }

    private static byte[] aad(UUID id) { return ("ai-provider:" + id).getBytes(StandardCharsets.UTF_8); }
    private static final String PCOLS = "id, name, kind, base_url AS \"baseUrl\", (api_key_enc IS NOT NULL) AS \"hasKey\", chat_model AS \"chatModel\", embedding_model AS \"embeddingModel\", created_at AS \"createdAt\"";

    // ---- providers (console) ----
    public List<Map<String, Object>> providers(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.DEVELOPER);
        return Rows.list(jdbc, "SELECT " + PCOLS + " FROM ai_providers WHERE organization_id = ? AND project_id = ? ORDER BY name", org, project);
    }

    public Map<String, Object> createProvider(UUID org, UUID project, UUID uid, ProviderRequest r) {
        access.require(org, project, uid, Role.ADMIN);
        hostGuard.checkUrl(r.baseUrl());
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO ai_providers (id, organization_id, project_id, name, kind, base_url, api_key_enc, chat_model, embedding_model) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    id, org, project, r.name().trim(), r.kind(), r.baseUrl().replaceAll("/+$", ""),
                    r.apiKey() == null || r.apiKey().isBlank() ? null : crypto.encrypt(r.apiKey().getBytes(StandardCharsets.UTF_8), aad(id)), r.chatModel(), r.embeddingModel());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("PROVIDER_EXISTS", "A provider with this name already exists");
        }
        audit.record(org, uid, "ai.provider.create", "ai_provider", id.toString(), Map.of("kind", r.kind()));
        return Rows.one(jdbc, "SELECT " + PCOLS + " FROM ai_providers WHERE id = ?", id);
    }

    public void deleteProvider(UUID org, UUID project, UUID uid, UUID id) {
        access.require(org, project, uid, Role.ADMIN);
        if (jdbc.update("DELETE FROM ai_providers WHERE id = ? AND organization_id = ? AND project_id = ?", id, org, project) == 0) throw ApiException.notFound("Provider");
    }

    public Map<String, Object> usageSummary(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.VIEWER);
        return Rows.one(jdbc, """
                SELECT COALESCE(sum(prompt_tokens), 0) AS "promptTokens", COALESCE(sum(completion_tokens), 0) AS "completionTokens", count(*) AS requests,
                       (SELECT count(*) FROM ai_documents WHERE organization_id = ? AND project_id = ?) AS documents
                FROM ai_usage WHERE organization_id = ? AND project_id = ? AND created_at >= """ + UsageService.MONTH_START, org, project, org, project);
    }

    // ---- gateway ----
    record Provider(UUID id, String kind, String baseUrl, String key, String chatModel, String embeddingModel) {}

    Provider resolve(UUID org, UUID project, String name) {
        Map<String, Object> p = name == null || name.isBlank()
                ? Rows.one(jdbc, "SELECT id, kind, base_url AS \"baseUrl\", api_key_enc AS \"keyEnc\", chat_model AS \"chatModel\", embedding_model AS \"embeddingModel\" FROM ai_providers WHERE organization_id = ? AND project_id = ? ORDER BY created_at LIMIT 1", org, project)
                : Rows.one(jdbc, "SELECT id, kind, base_url AS \"baseUrl\", api_key_enc AS \"keyEnc\", chat_model AS \"chatModel\", embedding_model AS \"embeddingModel\" FROM ai_providers WHERE organization_id = ? AND project_id = ? AND name = ?", org, project, name);
        if (p == null) throw ApiException.badRequest("NO_PROVIDER", "No AI provider configured for this project");
        UUID id = (UUID) p.get("id");
        String key = p.get("keyEnc") == null ? null : new String(crypto.decrypt((byte[]) p.get("keyEnc"), aad(id)), StandardCharsets.UTF_8);
        return new Provider(id, (String) p.get("kind"), (String) p.get("baseUrl"), key, (String) p.get("chatModel"), (String) p.get("embeddingModel"));
    }

    private JsonNode post(Provider p, String path, ObjectNode body) {
        try {
            hostGuard.checkUrl(p.baseUrl());
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(p.baseUrl() + path)).timeout(Duration.ofSeconds(120)).header("Content-Type", "application/json");
            if (p.key() != null) {
                if (p.kind().equals("ANTHROPIC")) b.header("x-api-key", p.key()).header("anthropic-version", "2023-06-01");
                else b.header("Authorization", "Bearer " + p.key());
            }
            HttpResponse<String> r = http.send(b.POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 != 2) throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY, "PROVIDER_ERROR", "AI provider returned HTTP " + r.statusCode());
            return mapper.readTree(r.body());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY, "PROVIDER_UNREACHABLE", "AI provider unreachable");
        }
    }

    private void record(UUID org, UUID project, Provider p, String kind, String model, int prompt, int completion) {
        jdbc.update("INSERT INTO ai_usage (organization_id, project_id, provider_id, kind, model, prompt_tokens, completion_tokens) VALUES (?, ?, ?, ?, ?, ?, ?)", org, project, p.id(), kind, model, prompt, completion);
        usage.add(org, project, "ai_tokens", (long) prompt + completion);
    }

    public Map<String, Object> chat(UUID org, UUID project, ChatRequest r) {
        Provider p = resolve(org, project, r.provider());
        String model = r.model() != null && !r.model().isBlank() ? r.model() : p.chatModel();
        if (model == null) throw ApiException.badRequest("NO_MODEL", "No model specified and the provider has no default chat model");
        ObjectNode body = mapper.createObjectNode().put("model", model);
        ArrayNode msgs = mapper.createArrayNode();
        if (p.kind().equals("ANTHROPIC")) {
            StringBuilder system = new StringBuilder();
            for (Message m : r.messages()) {
                if (m.role().equals("system")) system.append(m.content()).append('\n');
                else msgs.add(mapper.createObjectNode().put("role", m.role()).put("content", m.content()));
            }
            body.put("max_tokens", r.maxTokens() == null ? 1024 : r.maxTokens());
            if (system.length() > 0) body.put("system", system.toString().trim());
            body.set("messages", msgs);
            if (r.temperature() != null) body.put("temperature", Math.min(1.0, r.temperature()));
            JsonNode res = post(p, "/v1/messages", body);
            StringBuilder text = new StringBuilder();
            for (JsonNode c : res.path("content")) if ("text".equals(c.path("type").asText())) text.append(c.path("text").asText());
            int in = res.path("usage").path("input_tokens").asInt(), out = res.path("usage").path("output_tokens").asInt();
            record(org, project, p, "chat", model, in, out);
            return Map.of("content", text.toString(), "model", res.path("model").asText(model), "usage", Map.of("promptTokens", in, "completionTokens", out));
        }
        for (Message m : r.messages()) msgs.add(mapper.createObjectNode().put("role", m.role()).put("content", m.content()));
        body.set("messages", msgs);
        if (r.maxTokens() != null) body.put("max_tokens", r.maxTokens());
        if (r.temperature() != null) body.put("temperature", r.temperature());
        JsonNode res = post(p, "/chat/completions", body);
        int in = res.path("usage").path("prompt_tokens").asInt(), out = res.path("usage").path("completion_tokens").asInt();
        record(org, project, p, "chat", model, in, out);
        return Map.of("content", res.path("choices").path(0).path("message").path("content").asText(""), "model", res.path("model").asText(model), "usage", Map.of("promptTokens", in, "completionTokens", out));
    }

    List<float[]> embedAll(UUID org, UUID project, Provider p, List<String> input) {
        if (p.kind().equals("ANTHROPIC")) throw ApiException.badRequest("EMBEDDINGS_UNSUPPORTED", "Anthropic does not offer embeddings; configure an OPENAI_COMPATIBLE provider with an embedding model");
        if (p.embeddingModel() == null) throw ApiException.badRequest("NO_MODEL", "Provider has no embedding model configured");
        JsonNode res = post(p, "/embeddings", mapper.createObjectNode().put("model", p.embeddingModel()).set("input", mapper.valueToTree(input)));
        List<float[]> out = new ArrayList<>();
        for (JsonNode d : res.path("data")) {
            float[] v = new float[d.path("embedding").size()];
            for (int i = 0; i < v.length; i++) v[i] = (float) d.path("embedding").get(i).asDouble();
            out.add(v);
        }
        if (out.size() != input.size()) throw new ApiException(HttpStatus.BAD_GATEWAY, "PROVIDER_ERROR", "Embedding count mismatch");
        record(org, project, p, "embedding", p.embeddingModel(), res.path("usage").path("prompt_tokens").asInt(), 0);
        return out;
    }

    public Map<String, Object> embed(UUID org, UUID project, EmbedRequest r) {
        List<float[]> v = embedAll(org, project, resolve(org, project, r.provider()), r.input());
        return Map.of("embeddings", v, "dimensions", v.get(0).length);
    }

    // ---- retrieval ----
    static byte[] pack(float[] v) { ByteBuffer b = ByteBuffer.allocate(v.length * 4); for (float f : v) b.putFloat(f); return b.array(); }
    static float[] unpack(byte[] b) { ByteBuffer bb = ByteBuffer.wrap(b); float[] v = new float[b.length / 4]; for (int i = 0; i < v.length; i++) v[i] = bb.getFloat(); return v; }

    public static double cosine(float[] a, float[] b) {
        if (a.length != b.length) return -1;
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; }
        return na == 0 || nb == 0 ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    /** Paragraph-aware chunking: ~800 chars with 100-char overlap; never empty chunks. */
    public static List<String> chunk(String text) {
        List<String> out = new ArrayList<>();
        String t = text.replace("\r\n", "\n").trim();
        int size = 800, overlap = 100, i = 0;
        while (i < t.length()) {
            if (t.length() - i <= size) {
                String c = t.substring(i).trim();
                if (!c.isEmpty()) out.add(c);
                break;
            }
            int end = Math.min(t.length(), i + size);
            if (end < t.length()) {
                int cut = Math.max(t.lastIndexOf("\n\n", end - 1), t.lastIndexOf(". ", end - 1));
                if (cut > i + size / 2) end = cut + 1;
            }
            String c = t.substring(i, end).trim();
            if (!c.isEmpty()) out.add(c);
            if (end >= t.length()) break;
            i = Math.max(end - overlap, i + 1);
        }
        return out;
    }

    public Map<String, Object> ingest(UUID org, UUID project, IngestRequest r) {
        String collection = r.collection() == null || r.collection().isBlank() ? "default" : r.collection();
        List<String> chunks = chunk(r.text());
        if (chunks.size() > 200) throw ApiException.badRequest("TOO_LARGE", "Document produces more than 200 chunks; split it");
        Provider p = resolve(org, project, r.provider());
        List<float[]> vecs = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i += 32) vecs.addAll(embedAll(org, project, p, chunks.subList(i, Math.min(chunks.size(), i + 32))));
        String meta = r.metadata() == null ? "{}" : r.metadata().toString();
        for (int i = 0; i < chunks.size(); i++)
            jdbc.update("INSERT INTO ai_documents (organization_id, project_id, collection, content, embedding, metadata) VALUES (?, ?, ?, ?, ?, ?::jsonb)", org, project, collection, chunks.get(i), pack(vecs.get(i)), meta);
        return Map.of("collection", collection, "chunks", chunks.size());
    }

    public Map<String, Object> query(UUID org, UUID project, QueryRequest r) {
        String collection = r.collection() == null || r.collection().isBlank() ? "default" : r.collection();
        Provider p = resolve(org, project, r.provider());
        float[] q = embedAll(org, project, p, List.of(r.query())).get(0);
        int k = r.topK() == null ? 5 : r.topK();
        PriorityQueue<Object[]> heap = new PriorityQueue<>(Comparator.comparingDouble(o -> (double) o[0]));
        jdbc.query("SELECT id, content, embedding, metadata::text AS meta FROM ai_documents WHERE organization_id = ? AND project_id = ? AND collection = ? ORDER BY id DESC LIMIT ?",
                rs -> {
                    double s = cosine(q, unpack(rs.getBytes("embedding")));
                    heap.add(new Object[]{s, rs.getString("id"), rs.getString("content"), rs.getString("meta")});
                    if (heap.size() > k) heap.poll();
                }, org, project, collection, SCAN_LIMIT);
        List<Object[]> top = new ArrayList<>(heap);
        top.sort((a, b) -> Double.compare((double) b[0], (double) a[0]));
        List<Map<String, Object>> matches = new ArrayList<>();
        for (Object[] o : top) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o[1]); m.put("score", Math.round((double) o[0] * 10000) / 10000.0); m.put("content", o[2]);
            try { m.put("metadata", mapper.readTree((String) o[3])); } catch (Exception e) { m.put("metadata", Map.of()); }
            matches.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("matches", matches);
        if (Boolean.TRUE.equals(r.answer()) && !matches.isEmpty()) {
            StringBuilder ctx = new StringBuilder();
            for (int i = 0; i < matches.size(); i++) ctx.append("[").append(i + 1).append("] ").append(matches.get(i).get("content")).append("\n\n");
            out.put("answer", chat(org, project, new ChatRequest(List.of(
                    new Message("system", "Answer using only the numbered context. If the context does not contain the answer, say you don't know. Cite sources like [1]."),
                    new Message("user", "Context:\n" + ctx + "Question: " + r.query())), r.provider(), null, 800, 0.2)).get("content"));
        }
        return out;
    }

    public void deleteCollection(UUID org, UUID project, UUID uid, String collection) {
        access.require(org, project, uid, Role.DEVELOPER);
        jdbc.update("DELETE FROM ai_documents WHERE organization_id = ? AND project_id = ? AND collection = ?", org, project, collection);
    }

    public List<Map<String, Object>> collections(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.VIEWER);
        return Rows.list(jdbc, "SELECT collection, count(*) AS chunks, max(created_at) AS \"updatedAt\" FROM ai_documents WHERE organization_id = ? AND project_id = ? GROUP BY collection ORDER BY collection", org, project);
    }

    /** Rule-based assistant: no LLM involved — derives concrete suggestions from this project's own metrics and router stats. */
    public List<Map<String, Object>> recommendations(UUID org, UUID project, UUID uid, Map<String, Object> metrics, List<Map<String, Object>> rules) {
        access.require(org, project, uid, Role.VIEWER);
        List<Map<String, Object>> out = new ArrayList<>();
        double errRate = ((Number) metrics.get("errorRate")).doubleValue();
        double p95 = ((Number) metrics.get("p95")).doubleValue();
        long reqs = ((Number) metrics.get("requests")).longValue();
        if (reqs >= 50 && errRate > 0.02) out.add(rec("warning", "High server error rate", String.format(Locale.ROOT, "%.1f%% of requests failed with 5xx in the last 24h. Check the Errors tab and database connection health.", errRate * 100)));
        if (reqs >= 50 && p95 > 1000) out.add(rec("warning", "Slow p95 latency", String.format(Locale.ROOT, "p95 latency is %.0f ms. Enable a cache TTL on hot read rules in the Smart Router or add database indexes.", p95)));
        for (Map<String, Object> r : rules) {
            @SuppressWarnings("unchecked") Map<String, Object> st = (Map<String, Object>) r.get("stats");
            long n = st == null ? 0 : ((Number) st.get("requests")).longValue();
            long errs = st == null ? 0 : ((Number) st.get("errors")).longValue();
            if (n >= 50 && ((Number) r.get("cacheTtlSeconds")).intValue() == 0)
                out.add(rec("tip", "Cache candidate: " + r.get("name"), "This rule serves " + n + " requests with caching off. If its reads tolerate slight staleness, a 30-60 s TTL would cut database load."));
            if (n >= 20 && errs > 0 && r.get("fallbackConnectionId") == null)
                out.add(rec("tip", "No failover for rule: " + r.get("name"), errs + " errors with no fallback connection. Add a read replica as fallback so reads survive a primary outage."));
        }
        Integer keys = jdbc.queryForObject("SELECT count(*) FROM api_keys WHERE project_id = ? AND revoked_at IS NULL AND expires_at IS NULL", Integer.class, project);
        if (keys != null && keys > 0) out.add(rec("security", "API keys without expiry", keys + " active key(s) never expire. Rotate and set an expiry for production keys."));
        Integer providers = jdbc.queryForObject("SELECT count(*) FROM ai_providers WHERE project_id = ?", Integer.class, project);
        if (providers != null && providers == 0) out.add(rec("info", "No AI provider configured", "Add a provider to enable the AI gateway, embeddings and retrieval."));
        if (out.isEmpty()) out.add(rec("ok", "Nothing to flag", "No issues detected from the last 24 hours of activity."));
        return out;
    }

    private static Map<String, Object> rec(String severity, String title, String detail) { return Map.of("severity", severity, "title", title, "detail", detail); }
}
