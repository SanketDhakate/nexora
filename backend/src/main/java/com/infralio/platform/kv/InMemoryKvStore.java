package com.infralio.platform.kv;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnExpression("'${infralio.redis.url:}' == ''")
public class InMemoryKvStore implements KvStore {
    private record Entry(String value, long expiresAt) {}
    private static final int MAX = 100_000;
    private final ConcurrentHashMap<String, Entry> map = new ConcurrentHashMap<>();

    private static String k(UUID p, String key) { return p + ":" + key; }

    @Override
    public String get(UUID project, String key) {
        Entry e = map.get(k(project, key));
        if (e == null) return null;
        if (e.expiresAt() != 0 && e.expiresAt() < System.currentTimeMillis()) { map.remove(k(project, key), e); return null; }
        return e.value();
    }

    @Override
    public void put(UUID project, String key, String value, Integer ttlSeconds) {
        if (map.size() >= MAX) sweep();
        if (map.size() >= MAX) throw com.infralio.platform.common.ApiException.conflict("CACHE_FULL", "Cache capacity reached");
        map.put(k(project, key), new Entry(value, ttlSeconds == null || ttlSeconds <= 0 ? 0 : System.currentTimeMillis() + ttlSeconds * 1000L));
    }

    @Override public boolean delete(UUID project, String key) { return map.remove(k(project, key)) != null; }

    @Scheduled(fixedDelay = 60_000)
    void sweep() {
        long now = System.currentTimeMillis();
        map.entrySet().removeIf(e -> e.getValue().expiresAt() != 0 && e.getValue().expiresAt() < now);
    }
}
