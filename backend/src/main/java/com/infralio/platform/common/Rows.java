package com.infralio.platform.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** JSON-friendly row maps: jsonb -> tree, SQL arrays -> lists, timestamps -> Instant. Alias columns as "camelCase" in SQL. */
public final class Rows {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final RowMapper<Map<String, Object>> ROW = (rs, rowNum) -> {
        ResultSetMetaData md = rs.getMetaData();
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 1; i <= md.getColumnCount(); i++) m.put(md.getColumnLabel(i), convert(rs.getObject(i)));
        return m;
    };

    public static Object convert(Object o) {
        try {
            if (o instanceof Timestamp ts) return ts.toInstant();
            if (o instanceof java.sql.Array a) return Arrays.asList((Object[]) a.getArray());
            if (o != null && o.getClass().getName().equals("org.postgresql.util.PGobject")) {
                try { return MAPPER.readTree(o.toString()); } catch (Exception e) { return o.toString(); }
            }
        } catch (SQLException e) {
            return null;
        }
        return o;
    }

    private Rows() {}

    public static List<Map<String, Object>> list(JdbcTemplate jdbc, String sql, Object... args) { return jdbc.query(sql, ROW, args); }

    public static Map<String, Object> one(JdbcTemplate jdbc, String sql, Object... args) {
        List<Map<String, Object>> l = jdbc.query(sql, ROW, args);
        return l.isEmpty() ? null : l.get(0);
    }

    public static Map<String, Object> oneOr404(JdbcTemplate jdbc, String what, String sql, Object... args) {
        Map<String, Object> m = one(jdbc, sql, args);
        if (m == null) throw ApiException.notFound(what);
        return m;
    }
}
