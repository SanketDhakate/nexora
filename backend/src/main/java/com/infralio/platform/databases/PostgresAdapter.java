package com.infralio.platform.databases;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infralio.platform.common.ApiException;
import com.infralio.platform.common.Rows;
import com.infralio.platform.common.Tokens;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** PostgreSQL + pgvector. One small Hikari pool per registered connection. */
@Component
public class PostgresAdapter implements DatabaseAdapter {
    private static final Pattern IDENT = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,62}$");
    private static final Pattern SSL = Pattern.compile("^(disable|allow|prefer|require|verify-ca|verify-full)$");
    private final ConcurrentHashMap<UUID, HikariDataSource> pools = new ConcurrentHashMap<>();
    private final ObjectMapper mapper;

    public PostgresAdapter(ObjectMapper mapper) { this.mapper = mapper; }

    @Override public Set<Engine> engines() { return Set.of(Engine.POSTGRESQL, Engine.PGVECTOR); }

    private HikariDataSource pool(ConnectionSpec s) {
        return pools.computeIfAbsent(s.id(), id -> {
            if (!SSL.matcher(s.sslMode()).matches()) throw ApiException.badRequest("INVALID_SSL_MODE", "Unsupported sslMode");
            HikariConfig c = new HikariConfig();
            // stringtype=unspecified lets the server infer jsonb/uuid/timestamp from string parameters.
            c.setJdbcUrl("jdbc:postgresql://" + s.host() + ":" + s.port() + "/" + s.database()
                    + "?sslmode=" + s.sslMode() + "&connectTimeout=5&socketTimeout=60&stringtype=unspecified&ApplicationName=infralio");
            c.setUsername(s.username());
            c.setPassword(s.password());
            c.setMaximumPoolSize(5);
            c.setMinimumIdle(0);
            c.setConnectionTimeout(5000);
            c.setIdleTimeout(60_000);
            c.setInitializationFailTimeout(-1);   // never throw while building; fail on first use instead
            c.setPoolName("infralio-" + id.toString().substring(0, 8));
            c.setRegisterMbeans(false);
            return new HikariDataSource(c);
        });
    }

    @Override public void evict(UUID id) {
        HikariDataSource ds = pools.remove(id);
        if (ds != null) ds.close();
    }

    @Override
    public void ping(ConnectionSpec s, int timeoutMs) {
        try (Connection c = pool(s).getConnection(); Statement st = c.createStatement()) {
            st.setQueryTimeout(Math.max(1, timeoutMs / 1000));
            st.execute("SELECT 1");
        } catch (SQLException e) {
            throw new ConnectivityException("PostgreSQL unreachable: " + e.getMessage(), e);
        }
    }

    static String ident(String name) {
        if (name == null) throw ApiException.badRequest("INVALID_IDENTIFIER", "Identifier is required");
        String[] parts = name.split("\\.", -1);
        if (parts.length > 2) throw ApiException.badRequest("INVALID_IDENTIFIER", "Invalid identifier: " + name);
        StringBuilder out = new StringBuilder();
        for (String p : parts) {
            if (!IDENT.matcher(p).matches()) throw ApiException.badRequest("INVALID_IDENTIFIER", "Invalid identifier: " + name);
            if (out.length() > 0) out.append('.');
            out.append('"').append(p).append('"');
        }
        return out.toString();
    }

    @Override
    public Object execute(ConnectionSpec s, DbRequest r, int timeoutMs) {
        int timeoutSec = Math.max(1, (int) Math.ceil(timeoutMs / 1000.0));
        try (Connection c = pool(s).getConnection()) {
            return switch (r.op()) {
                case SELECT -> {
                    StringBuilder sql = new StringBuilder("SELECT * FROM ").append(ident(r.target()));
                    List<Object> args = where(sql, r.filter());
                    sql.append(" LIMIT ").append(r.rowLimit());
                    yield readOnly(c, sql.toString(), args, timeoutSec, r.rowLimit());
                }
                case INSERT -> {
                    Map<String, Object> v = requireValues(r);
                    List<String> cols = new ArrayList<>(v.keySet());
                    StringBuilder sql = new StringBuilder("INSERT INTO ").append(ident(r.target())).append(" (");
                    sql.append(String.join(", ", cols.stream().map(PostgresAdapter::ident).toList())).append(") VALUES (");
                    sql.append(String.join(", ", Collections.nCopies(cols.size(), "?"))).append(") RETURNING *");
                    yield write(c, sql.toString(), cols.stream().map(v::get).toList(), timeoutSec);
                }
                case UPDATE -> {
                    Map<String, Object> v = requireValues(r);
                    requireFilter(r);
                    List<String> cols = new ArrayList<>(v.keySet());
                    StringBuilder sql = new StringBuilder("UPDATE ").append(ident(r.target())).append(" SET ");
                    sql.append(String.join(", ", cols.stream().map(k -> ident(k) + " = ?").toList()));
                    List<Object> args = new ArrayList<>(cols.stream().map(v::get).toList());
                    args.addAll(where(sql, r.filter()));
                    sql.append(" RETURNING *");
                    yield write(c, sql.toString(), args, timeoutSec);
                }
                case DELETE -> {
                    requireFilter(r);
                    StringBuilder sql = new StringBuilder("DELETE FROM ").append(ident(r.target()));
                    List<Object> args = where(sql, r.filter());
                    sql.append(" RETURNING *");
                    yield write(c, sql.toString(), args, timeoutSec);
                }
                case RAW_READ -> {
                    if (r.statement() == null || r.statement().isBlank()) throw ApiException.badRequest("STATEMENT_REQUIRED", "statement is required");
                    yield readOnly(c, r.statement(), r.params() == null ? List.of() : r.params(), timeoutSec, r.rowLimit());
                }
                case RAW_WRITE -> {
                    if (r.statement() == null || r.statement().isBlank()) throw ApiException.badRequest("STATEMENT_REQUIRED", "statement is required");
                    yield write(c, r.statement(), r.params() == null ? List.of() : r.params(), timeoutSec);
                }
                case COMMAND -> throw ApiException.badRequest("UNSUPPORTED_OPERATION", "COMMAND is for Redis connections");
            };
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    private static RuntimeException translate(SQLException e) {
        if (e instanceof SQLTransientException || e instanceof SQLNonTransientConnectionException || "57014".equals(e.getSQLState())
                || (e.getSQLState() != null && e.getSQLState().startsWith("08")))
            return new ConnectivityException("PostgreSQL unavailable: " + e.getMessage(), e);
        return ApiException.badRequest("DB_ERROR", e.getMessage() == null ? "Database error" : e.getMessage().split("\n")[0]);
    }

    private static Map<String, Object> requireValues(DbRequest r) {
        if (r.values() == null || r.values().isEmpty()) throw ApiException.badRequest("VALUES_REQUIRED", "values are required");
        return r.values();
    }

    private static void requireFilter(DbRequest r) {
        if (r.filter() == null || r.filter().isEmpty())
            throw ApiException.badRequest("FILTER_REQUIRED", "A non-empty filter is required for UPDATE/DELETE");
    }

    private List<Object> where(StringBuilder sql, Map<String, Object> filter) {
        List<Object> args = new ArrayList<>();
        if (filter == null || filter.isEmpty()) return args;
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Object> e : filter.entrySet()) {
            String col = ident(e.getKey());
            if (e.getValue() == null) parts.add(col + " IS NULL");
            else { parts.add(col + " = ?"); args.add(e.getValue()); }
        }
        sql.append(" WHERE ").append(String.join(" AND ", parts));
        return args;
    }

    private void bind(PreparedStatement ps, List<Object> args) throws SQLException {
        for (int i = 0; i < args.size(); i++) {
            Object v = args.get(i);
            if (v instanceof Map || v instanceof List) {
                try { v = mapper.writeValueAsString(v); } catch (Exception e) { throw new SQLException("Unserializable parameter"); }
            }
            ps.setObject(i + 1, v);
        }
    }

    private List<Map<String, Object>> readOnly(Connection c, String sql, List<Object> args, int timeoutSec, int maxRows) throws SQLException {
        c.setReadOnly(true);          // must precede setAutoCommit(false): pgjdbc applies read-only per transaction
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setQueryTimeout(timeoutSec);
            ps.setMaxRows(maxRows);
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) { return rows(rs); }
        } finally {
            c.rollback();
        }
    }

    private Object write(Connection c, String sql, List<Object> args, int timeoutSec) throws SQLException {
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setQueryTimeout(timeoutSec);
            bind(ps, args);
            boolean hasRs = ps.execute();
            Object out;
            if (hasRs) { try (ResultSet rs = ps.getResultSet()) { out = rows(rs); } }
            else out = Map.of("updated", ps.getUpdateCount());
            c.commit();
            return out;
        } catch (SQLException e) {
            c.rollback();
            throw e;
        }
    }

    private static List<Map<String, Object>> rows(ResultSet rs) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        int n = md.getColumnCount();
        List<Map<String, Object>> out = new ArrayList<>();
        while (rs.next()) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (int i = 1; i <= n; i++) m.put(md.getColumnLabel(i), Rows.convert(rs.getObject(i)));
            out.add(m);
        }
        return out;
    }

    @Override
    public Map<String, Object> introspect(ConnectionSpec s) {
        try (Connection c = pool(s).getConnection()) {
            c.setReadOnly(true);
            Map<String, Map<String, Object>> tables = new LinkedHashMap<>();
            Set<String> pks = new HashSet<>();
            try (Statement st = c.createStatement()) {
                st.setQueryTimeout(15);
                try (ResultSet rs = st.executeQuery("""
                        SELECT tc.table_name, kcu.column_name FROM information_schema.table_constraints tc
                        JOIN information_schema.key_column_usage kcu ON tc.constraint_name = kcu.constraint_name AND tc.table_schema = kcu.table_schema
                        WHERE tc.constraint_type = 'PRIMARY KEY' AND tc.table_schema = 'public'""")) {
                    while (rs.next()) pks.add(rs.getString(1) + "." + rs.getString(2));
                }
                try (ResultSet rs = st.executeQuery("""
                        SELECT table_name, column_name, data_type, is_nullable FROM information_schema.columns
                        WHERE table_schema = 'public' ORDER BY table_name, ordinal_position""")) {
                    while (rs.next()) {
                        String t = rs.getString(1);
                        Map<String, Object> table = tables.computeIfAbsent(t, k -> {
                            Map<String, Object> m = new LinkedHashMap<>();
                            m.put("name", k);
                            m.put("columns", new ArrayList<Map<String, Object>>());
                            return m;
                        });
                        @SuppressWarnings("unchecked") List<Map<String, Object>> cols = (List<Map<String, Object>>) table.get("columns");
                        Map<String, Object> col = new LinkedHashMap<>();
                        col.put("name", rs.getString(2));
                        col.put("type", rs.getString(3));
                        col.put("nullable", "YES".equals(rs.getString(4)));
                        col.put("primaryKey", pks.contains(t + "." + rs.getString(2)));
                        cols.add(col);
                    }
                }
                List<Map<String, Object>> relations = new ArrayList<>();
                try (ResultSet rs = st.executeQuery("""
                        SELECT tc.table_name, kcu.column_name, ccu.table_name, ccu.column_name
                        FROM information_schema.table_constraints tc
                        JOIN information_schema.key_column_usage kcu ON tc.constraint_name = kcu.constraint_name AND tc.table_schema = kcu.table_schema
                        JOIN information_schema.constraint_column_usage ccu ON ccu.constraint_name = tc.constraint_name AND ccu.table_schema = tc.table_schema
                        WHERE tc.constraint_type = 'FOREIGN KEY' AND tc.table_schema = 'public'""")) {
                    while (rs.next()) relations.add(Map.of("table", rs.getString(1), "column", rs.getString(2), "refTable", rs.getString(3), "refColumn", rs.getString(4)));
                }
                return Map.of("tables", new ArrayList<>(tables.values()), "relations", relations);
            }
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    @Override
    public Map<String, Object> stats(ConnectionSpec s) {
        Map<String, Object> out = new LinkedHashMap<>();
        HikariDataSource ds = pool(s);
        var mx = ds.getHikariPoolMXBean();
        if (mx != null) out.put("pool", Map.of("active", mx.getActiveConnections(), "idle", mx.getIdleConnections(),
                "total", mx.getTotalConnections(), "waiting", mx.getThreadsAwaitingConnection(), "max", ds.getMaximumPoolSize()));
        try (Connection c = ds.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("""
                     SELECT pg_database_size(current_database()), numbackends, xact_commit, xact_rollback, blks_hit, blks_read
                     FROM pg_stat_database WHERE datname = current_database()""")) {
            if (rs.next()) {
                long hit = rs.getLong(5), read = rs.getLong(6);
                out.put("sizeBytes", rs.getLong(1));
                out.put("connections", rs.getInt(2));
                out.put("commits", rs.getLong(3));
                out.put("rollbacks", rs.getLong(4));
                out.put("cacheHitRatio", hit + read == 0 ? null : (double) hit / (hit + read));
            }
        } catch (SQLException e) {
            throw translate(e);
        }
        return out;
    }

    // ---- versioned migrations (tracked inside the target database) ----

    public List<Map<String, Object>> listMigrations(ConnectionSpec s) {
        try (Connection c = pool(s).getConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS infralio_schema_migrations (version INT PRIMARY KEY, name TEXT NOT NULL, checksum CHAR(64) NOT NULL, applied_at TIMESTAMPTZ NOT NULL DEFAULT now())");
            try (ResultSet rs = st.executeQuery("SELECT version, name, checksum, applied_at FROM infralio_schema_migrations ORDER BY version")) {
                List<Map<String, Object>> out = new ArrayList<>();
                while (rs.next()) out.add(Map.of("version", rs.getInt(1), "name", rs.getString(2), "checksum", rs.getString(3), "appliedAt", rs.getTimestamp(4).toInstant().toString()));
                return out;
            }
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    public void applyMigration(ConnectionSpec s, int version, String name, String sql) {
        listMigrations(s);   // ensures the tracking table exists
        try (Connection c = pool(s).getConnection()) {
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                int max = 0;
                try (ResultSet rs = st.executeQuery("SELECT COALESCE(max(version), 0) FROM infralio_schema_migrations")) { if (rs.next()) max = rs.getInt(1); }
                if (version <= max) throw ApiException.conflict("MIGRATION_OUT_OF_ORDER", "Version must be greater than the latest applied version (" + max + ")");
                st.execute(sql);
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO infralio_schema_migrations (version, name, checksum) VALUES (?, ?, ?)")) {
                    ps.setInt(1, version);
                    ps.setString(2, name);
                    ps.setString(3, Tokens.sha256Hex(sql));
                    ps.executeUpdate();
                }
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw translate(e);
        }
    }
}
