package com.infralio.platform.databases;

import com.infralio.platform.common.ApiException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Engine-neutral request. SQL/Mongo/OpenSearch use target+filter/values; RAW_* take a statement; Redis uses command. */
public record DbRequest(String target, String operation, Map<String, Object> filter, Map<String, Object> values, Integer limit,
                        String statement, List<Object> params, List<String> command) {
    public enum Op { SELECT, INSERT, UPDATE, DELETE, RAW_READ, RAW_WRITE, COMMAND }

    private static final Set<String> READ_COMMANDS = Set.of("GET", "MGET", "EXISTS", "TTL", "HGET", "HGETALL", "SMEMBERS", "LRANGE", "STRLEN", "TYPE");

    public Op op() {
        if (operation == null || operation.isBlank()) throw ApiException.badRequest("INVALID_OPERATION", "operation is required");
        try { return Op.valueOf(operation.trim().toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { throw ApiException.badRequest("INVALID_OPERATION", "Unknown operation " + operation); }
    }

    public boolean isRead() {
        Op o = op();
        if (o == Op.COMMAND) return command != null && !command.isEmpty() && READ_COMMANDS.contains(command.get(0).toUpperCase(Locale.ROOT));
        return o == Op.SELECT || o == Op.RAW_READ;
    }

    public int rowLimit() { return limit == null ? 100 : Math.max(1, Math.min(limit, 1000)); }
}
