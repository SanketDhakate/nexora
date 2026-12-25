package com.infralio.platform.databases;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.Role;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConnectionService {
    public record CreateConnectionRequest(@NotBlank @Size(max = 120) String name, @NotNull Engine engine,
            @NotBlank @Size(max = 255) @Pattern(regexp = "^[A-Za-z0-9._:\\-\\[\\]]+$", message = "invalid host") String host,
            @NotNull @Min(1) @Max(65535) Integer port,
            @Pattern(regexp = "^[A-Za-z0-9_.\\-]{0,120}$", message = "invalid database name") String databaseName,
            @Size(max = 200) String username, @Size(max = 500) String password, String sslMode, UUID environmentId) {}
    public record ApplyMigrationRequest(@NotNull @Min(1) Integer version, @NotBlank @Size(max = 120) String name, @NotBlank @Size(max = 200000) String sql) {}

    private final JdbcTemplate jdbc;
    private final ProjectAccess access;
    private final CryptoService crypto;
    private final AdapterRegistry adapters;
    private final HostGuard hostGuard;
    private final AuditService audit;
    private final ObjectMapper mapper;
    private final PostgresAdapter postgres;

    public ConnectionService(JdbcTemplate jdbc, ProjectAccess access, CryptoService crypto, AdapterRegistry adapters, HostGuard hostGuard,
                             AuditService audit, ObjectMapper mapper, PostgresAdapter postgres) {
        this.jdbc = jdbc;
        this.access = access;
        this.crypto = crypto;
        this.adapters = adapters;
        this.hostGuard = hostGuard;
        this.audit = audit;
        this.mapper = mapper;
        this.postgres = postgres;
    }

    private static final String VIEW = "id, name, engine, host, port, database_name AS \"databaseName\", ssl_mode AS \"sslMode\", status, last_checked_at AS \"lastCheckedAt\", created_at AS \"createdAt\", environment_id AS \"environmentId\"";

    @Transactional
    public Map<String, Object> create(UUID orgId, UUID projectId, UUID userId, CreateConnectionRequest req) {
        access.require(orgId, projectId, userId, Role.ADMIN);
        hostGuard.check(req.host());
        String ssl = req.sslMode() == null || req.sslMode().isBlank() ? "require" : req.sslMode();
        UUID id = UUID.randomUUID();
        byte[] enc = encryptCredentials(id, req.username(), req.password());
        try {
            jdbc.update("""
                    INSERT INTO database_connections (id, organization_id, project_id, environment_id, name, engine, host, port, database_name, credentials_enc, ssl_mode)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    id, orgId, projectId, req.environmentId(), req.name().trim(), req.engine().name(), req.host(), req.port(), req.databaseName(), enc, ssl);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("NAME_TAKEN", "A connection with this name already exists");
        }
        audit.record(orgId, userId, "database.create", "database_connection", id.toString(), Map.of("engine", req.engine().name()));
        return get(orgId, projectId, id);
    }

    public List<Map<String, Object>> list(UUID orgId, UUID projectId, UUID userId) {
        access.require(orgId, projectId, userId, Role.VIEWER);
        return Rows.list(jdbc, "SELECT " + VIEW + " FROM database_connections WHERE organization_id = ? AND project_id = ? ORDER BY name", orgId, projectId);
    }

    private Map<String, Object> get(UUID orgId, UUID projectId, UUID id) {
        return Rows.oneOr404(jdbc, "Database connection", "SELECT " + VIEW + " FROM database_connections WHERE id = ? AND organization_id = ? AND project_id = ?", id, orgId, projectId);
    }

    @Transactional
    public void delete(UUID orgId, UUID projectId, UUID userId, UUID id) {
        access.require(orgId, projectId, userId, Role.ADMIN);
        int n = jdbc.update("DELETE FROM database_connections WHERE id = ? AND organization_id = ? AND project_id = ?", id, orgId, projectId);
        if (n == 0) throw ApiException.notFound("Database connection");
        adapters.evict(id);
        audit.record(orgId, userId, "database.delete", "database_connection", id.toString(), Map.of());
    }

    /** Loads and decrypts. Callers must have authorized the (org, project) pair already. */
    public ConnectionSpec spec(UUID orgId, UUID projectId, UUID id) {
        List<ConnectionSpec> l = jdbc.query("SELECT engine, host, port, database_name, credentials_enc, ssl_mode FROM database_connections WHERE id = ? AND organization_id = ? AND project_id = ?",
                (rs, i) -> {
                    JsonNode cred;
                    try { cred = mapper.readTree(crypto.decrypt(rs.getBytes("credentials_enc"), id.toString().getBytes(StandardCharsets.UTF_8))); }
                    catch (java.io.IOException e) { throw new IllegalStateException(e); }
                    return new ConnectionSpec(id, Engine.valueOf(rs.getString("engine")), rs.getString("host"), rs.getInt("port"),
                            rs.getString("database_name"), cred.path("u").asText(""), cred.path("p").asText(""), rs.getString("ssl_mode"));
                }, id, orgId, projectId);
        if (l.isEmpty()) throw ApiException.notFound("Database connection");
        return l.get(0);
    }

    private byte[] encryptCredentials(UUID id, String user, String pass) {
        try {
            byte[] json = mapper.writeValueAsBytes(Map.of("u", user == null ? "" : user, "p", pass == null ? "" : pass));
            return crypto.encrypt(json, id.toString().getBytes(StandardCharsets.UTF_8));   // AAD binds ciphertext to its row
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public Map<String, Object> test(UUID orgId, UUID projectId, UUID userId, UUID id) {
        access.require(orgId, projectId, userId, Role.DEVELOPER);
        ConnectionSpec s = spec(orgId, projectId, id);
        long t0 = System.nanoTime();
        String error = null;
        try { adapters.forEngine(s.engine()).ping(s, 5000); }
        catch (ConnectivityException e) { error = e.getMessage(); }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        jdbc.update("UPDATE database_connections SET status = ?, last_checked_at = now() WHERE id = ?", error == null ? "HEALTHY" : "UNREACHABLE", id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", error == null);
        out.put("latencyMs", ms);
        out.put("error", error);
        return out;
    }

    public Map<String, Object> schema(UUID orgId, UUID projectId, UUID userId, UUID id) {
        access.require(orgId, projectId, userId, Role.DEVELOPER);
        ConnectionSpec s = spec(orgId, projectId, id);
        return adapters.forEngine(s.engine()).introspect(s);
    }

    public Map<String, Object> stats(UUID orgId, UUID projectId, UUID userId, UUID id) {
        access.require(orgId, projectId, userId, Role.DEVELOPER);
        ConnectionSpec s = spec(orgId, projectId, id);
        return adapters.forEngine(s.engine()).stats(s);
    }

    /** Query explorer: developers may read; writes need ADMIN. Goes straight to the connection (bypasses router rules/cache). */
    public Object explore(UUID orgId, UUID projectId, UUID userId, UUID id, DbRequest req) {
        access.require(orgId, projectId, userId, req.isRead() ? Role.DEVELOPER : Role.ADMIN);
        ConnectionSpec s = spec(orgId, projectId, id);
        try {
            Object res = adapters.forEngine(s.engine()).execute(s, req, 15000);
            if (!req.isRead()) audit.record(orgId, userId, "database.write", "database_connection", id.toString(), Map.of("operation", req.op().name()));
            return res;
        } catch (ConnectivityException e) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY, "DB_UNAVAILABLE", e.getMessage());
        }
    }

    public List<Map<String, Object>> migrations(UUID orgId, UUID projectId, UUID userId, UUID id) {
        access.require(orgId, projectId, userId, Role.DEVELOPER);
        return postgres.listMigrations(requirePostgres(spec(orgId, projectId, id)));
    }

    public void applyMigration(UUID orgId, UUID projectId, UUID userId, UUID id, ApplyMigrationRequest req) {
        access.require(orgId, projectId, userId, Role.ADMIN);
        try {
            postgres.applyMigration(requirePostgres(spec(orgId, projectId, id)), req.version(), req.name().trim(), req.sql());
        } catch (ConnectivityException e) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY, "DB_UNAVAILABLE", e.getMessage());
        }
        audit.record(orgId, userId, "database.migrate", "database_connection", id.toString(), Map.of("version", req.version(), "checksum", Tokens.sha256Hex(req.sql())));
    }

    private static ConnectionSpec requirePostgres(ConnectionSpec s) {
        if (s.engine() != Engine.POSTGRESQL && s.engine() != Engine.PGVECTOR)
            throw ApiException.badRequest("UNSUPPORTED", "Migrations are supported for PostgreSQL connections only");
        return s;
    }
}
