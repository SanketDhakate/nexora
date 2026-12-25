package com.infralio.platform.kv;

import com.infralio.platform.common.InfralioProperties;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import jakarta.annotation.PreDestroy;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnExpression("'${infralio.redis.url:}' != ''")
public class RedisKvStore implements KvStore {
    private final RedisClient client;
    private final StatefulRedisConnection<String, String> conn;

    public RedisKvStore(InfralioProperties props) {
        this.client = RedisClient.create(props.redis().url());
        this.conn = client.connect();
    }

    private static String k(UUID p, String key) { return "nx:" + p + ":" + key; }

    @Override public String get(UUID project, String key) { return conn.sync().get(k(project, key)); }

    @Override
    public void put(UUID project, String key, String value, Integer ttlSeconds) {
        if (ttlSeconds == null || ttlSeconds <= 0) conn.sync().set(k(project, key), value);
        else conn.sync().setex(k(project, key), ttlSeconds, value);
    }

    @Override public boolean delete(UUID project, String key) { return conn.sync().del(k(project, key)) > 0; }

    @PreDestroy void close() { conn.close(); client.shutdown(); }
}
