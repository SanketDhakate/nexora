package com.infralio.platform.databases;

import java.util.Map;
import java.util.UUID;

public interface DatabaseAdapter {
    java.util.Set<Engine> engines();
    Object execute(ConnectionSpec spec, DbRequest req, int timeoutMs);
    void ping(ConnectionSpec spec, int timeoutMs);
    /** Drop pooled resources for a connection (called on update/delete). */
    void evict(UUID connectionId);
    default Map<String, Object> introspect(ConnectionSpec spec) {
        throw com.infralio.platform.common.ApiException.badRequest("UNSUPPORTED", "Schema introspection is not available for this engine");
    }
    default Map<String, Object> stats(ConnectionSpec spec) { return Map.of(); }
}
