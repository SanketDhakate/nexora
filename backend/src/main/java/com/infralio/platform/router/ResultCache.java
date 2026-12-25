package com.infralio.platform.router;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Bounded in-memory TTL cache for router read results. Keys are prefixed project|target| so a write can invalidate precisely. */
@Component
public class ResultCache {
    private record Entry(Object value, long expiresAt) {}
    private static final int MAX_ENTRIES = 10_000;
    private final ConcurrentHashMap<String, Entry> map = new ConcurrentHashMap<>();

    static String prefix(UUID project, String target) { return project + "|" + target + "|"; }

    public Object get(String key, long now) {
        Entry e = map.get(key);
        if (e == null) return null;
        if (e.expiresAt() < now) { map.remove(key, e); return null; }
        return e.value();
    }

    public void put(String key, Object value, int ttlSeconds, long now) {
        if (map.size() >= MAX_ENTRIES) {
            map.entrySet().removeIf(en -> en.getValue().expiresAt() < now);
            if (map.size() >= MAX_ENTRIES) map.clear();
        }
        map.put(key, new Entry(value, now + ttlSeconds * 1000L));
    }

    public void invalidate(UUID project, String target) {
        String p = prefix(project, target);
        map.keySet().removeIf(k -> k.startsWith(p));
    }

    public int size() { return map.size(); }
}
