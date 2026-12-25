package com.infralio.platform.databases;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.*;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.infralio.platform.common.ApiException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.bson.Document;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;
import org.springframework.stereotype.Component;

@Component
public class MongoAdapter implements DatabaseAdapter {
    private static final Pattern COLL = Pattern.compile("^[A-Za-z0-9_.-]{1,120}$");
    private static final JsonWriterSettings JSON = JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).build();
    private final ConcurrentHashMap<UUID, MongoClient> clients = new ConcurrentHashMap<>();
    private final ObjectMapper mapper;

    public MongoAdapter(ObjectMapper mapper) { this.mapper = mapper; }

    @Override public Set<Engine> engines() { return Set.of(Engine.MONGODB); }

    private MongoClient client(ConnectionSpec s) {
        return clients.computeIfAbsent(s.id(), id -> {
            MongoClientSettings.Builder b = MongoClientSettings.builder()
                    .applyToClusterSettings(c -> c.hosts(List.of(new ServerAddress(s.host(), s.port()))).serverSelectionTimeout(5, TimeUnit.SECONDS))
                    .applyToSocketSettings(c -> c.connectTimeout(5, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS))
                    .applyToConnectionPoolSettings(c -> c.maxSize(5));
            if (s.username() != null && !s.username().isBlank())
                b.credential(MongoCredential.createCredential(s.username(), "admin", s.password().toCharArray()));
            if (!"disable".equals(s.sslMode())) b.applyToSslSettings(c -> c.enabled(true));
            return MongoClients.create(b.build());
        });
    }

    @Override public void evict(UUID id) {
        MongoClient c = clients.remove(id);
        if (c != null) c.close();
    }

    @Override
    public void ping(ConnectionSpec s, int timeoutMs) {
        try { client(s).getDatabase(s.database()).runCommand(new Document("ping", 1)); }
        catch (MongoException e) { throw new ConnectivityException("MongoDB unreachable: " + e.getMessage(), e); }
    }

    private static void checkKeys(Object o) {
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                String k = String.valueOf(e.getKey());
                if (k.startsWith("$") || k.contains("\0")) throw ApiException.badRequest("OPERATOR_NOT_ALLOWED", "Operator keys are not allowed: " + k);
                checkKeys(e.getValue());
            }
        } else if (o instanceof List<?> l) l.forEach(MongoAdapter::checkKeys);
    }

    @Override
    public Object execute(ConnectionSpec s, DbRequest r, int timeoutMs) {
        String t = r.target();
        if (t == null || !COLL.matcher(t).matches() || t.startsWith("system."))
            throw ApiException.badRequest("INVALID_IDENTIFIER", "Invalid collection name");
        checkKeys(r.filter());
        checkKeys(r.values());
        try {
            MongoDatabase db = client(s).getDatabase(s.database());
            MongoCollection<Document> coll = db.getCollection(t);
            Document filter = r.filter() == null ? new Document() : new Document(r.filter());
            return switch (r.op()) {
                case SELECT -> {
                    List<Map<String, Object>> out = new ArrayList<>();
                    for (Document d : coll.find(filter).limit(r.rowLimit()).maxTime(timeoutMs, TimeUnit.MILLISECONDS)) out.add(toMap(d));
                    yield out;
                }
                case INSERT -> {
                    if (r.values() == null || r.values().isEmpty()) throw ApiException.badRequest("VALUES_REQUIRED", "values are required");
                    Document d = new Document(r.values());
                    coll.insertOne(d);
                    yield toMap(d);
                }
                case UPDATE -> {
                    if (filter.isEmpty()) throw ApiException.badRequest("FILTER_REQUIRED", "A non-empty filter is required for UPDATE/DELETE");
                    if (r.values() == null || r.values().isEmpty()) throw ApiException.badRequest("VALUES_REQUIRED", "values are required");
                    com.mongodb.client.result.UpdateResult res = coll.updateMany(filter, new Document("$set", new Document(r.values())));
                    yield Map.of("matched", res.getMatchedCount(), "modified", res.getModifiedCount());
                }
                case DELETE -> {
                    if (filter.isEmpty()) throw ApiException.badRequest("FILTER_REQUIRED", "A non-empty filter is required for UPDATE/DELETE");
                    yield Map.of("deleted", coll.deleteMany(filter).getDeletedCount());
                }
                default -> throw ApiException.badRequest("UNSUPPORTED_OPERATION", "MongoDB supports SELECT, INSERT, UPDATE and DELETE");
            };
        } catch (MongoTimeoutException | MongoSocketException e) {
            throw new ConnectivityException("MongoDB unavailable: " + e.getMessage(), e);
        } catch (MongoExecutionTimeoutException e) {
            throw new ConnectivityException("MongoDB query timed out", e);
        } catch (MongoException e) {
            throw ApiException.badRequest("DB_ERROR", "MongoDB error: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(Document d) {
        try { return mapper.readValue(d.toJson(JSON), Map.class); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    @Override
    public Map<String, Object> introspect(ConnectionSpec s) {
        try {
            List<Map<String, Object>> tables = new ArrayList<>();
            for (String name : client(s).getDatabase(s.database()).listCollectionNames())
                tables.add(Map.of("name", name, "columns", List.of()));
            return Map.of("tables", tables, "relations", List.of());
        } catch (MongoException e) {
            throw new ConnectivityException("MongoDB unavailable: " + e.getMessage(), e);
        }
    }
}
