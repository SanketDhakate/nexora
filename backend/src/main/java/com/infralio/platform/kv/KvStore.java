package com.infralio.platform.kv;

import java.util.UUID;

/** Managed per-project key/value cache. Backed by Redis when INFRALIO_REDIS_URL is set, otherwise by a bounded in-memory map. */
public interface KvStore {
    String get(UUID project, String key);
    void put(UUID project, String key, String value, Integer ttlSeconds);
    boolean delete(UUID project, String key);
}
