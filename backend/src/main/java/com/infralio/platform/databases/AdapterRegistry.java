package com.infralio.platform.databases;

import com.infralio.platform.common.ApiException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class AdapterRegistry {
    private final Map<Engine, DatabaseAdapter> byEngine = new EnumMap<>(Engine.class);
    private final List<DatabaseAdapter> all;

    public AdapterRegistry(List<DatabaseAdapter> adapters) {
        this.all = adapters;
        adapters.forEach(a -> a.engines().forEach(e -> byEngine.put(e, a)));
    }

    public DatabaseAdapter forEngine(Engine e) {
        DatabaseAdapter a = byEngine.get(e);
        if (a == null) throw ApiException.badRequest("UNSUPPORTED_ENGINE", "No adapter for " + e);
        return a;
    }

    public void evict(UUID connectionId) { all.forEach(a -> a.evict(connectionId)); }
}
