package com.infralio.platform.databases;

import com.infralio.platform.common.ApiException;
import io.lettuce.core.*;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

@Component
public class RedisAdapter implements DatabaseAdapter {
    private record Handle(RedisClient client, StatefulRedisConnection<String, String> conn) {}
    private final ConcurrentHashMap<UUID, Handle> handles = new ConcurrentHashMap<>();

    @Override public Set<Engine> engines() { return Set.of(Engine.REDIS); }

    private Handle handle(ConnectionSpec s) {
        return handles.computeIfAbsent(s.id(), id -> {
            RedisURI.Builder b = RedisURI.builder().withHost(s.host()).withPort(s.port()).withTimeout(Duration.ofSeconds(5));
            if (s.password() != null && !s.password().isBlank()) {
                if (s.username() != null && !s.username().isBlank()) b.withAuthentication(s.username(), s.password().toCharArray());
                else b.withPassword(s.password().toCharArray());
            }
            if (!"disable".equals(s.sslMode())) b.withSsl(true);
            if (s.database() != null && s.database().matches("\\d{1,2}")) b.withDatabase(Integer.parseInt(s.database()));
            RedisClient client = RedisClient.create(b.build());
            client.setOptions(ClientOptions.builder().autoReconnect(true).socketOptions(SocketOptions.builder().connectTimeout(Duration.ofSeconds(5)).build()).build());
            return new Handle(client, client.connect());
        });
    }

    @Override public void evict(UUID id) {
        Handle h = handles.remove(id);
        if (h != null) { h.conn().close(); h.client().shutdown(); }
    }

    @Override
    public void ping(ConnectionSpec s, int timeoutMs) {
        try {
            Handle h = handle(s);
            h.conn().setTimeout(Duration.ofMillis(timeoutMs));
            h.conn().sync().ping();
        } catch (RedisException e) {
            evict(s.id());
            throw new ConnectivityException("Redis unreachable: " + e.getMessage(), e);
        }
    }

    @Override
    public Object execute(ConnectionSpec s, DbRequest r, int timeoutMs) {
        if (r.op() != DbRequest.Op.COMMAND) throw ApiException.badRequest("UNSUPPORTED_OPERATION", "Redis supports COMMAND only");
        List<String> cmd = r.command();
        if (cmd == null || cmd.isEmpty()) throw ApiException.badRequest("COMMAND_REQUIRED", "command is required");
        String name = cmd.get(0).toUpperCase(Locale.ROOT);
        try {
            Handle h = handle(s);
            h.conn().setTimeout(Duration.ofMillis(timeoutMs));
            RedisCommands<String, String> c = h.conn().sync();
            return switch (name) {
                case "GET" -> c.get(arg(cmd, 1));
                case "MGET" -> {
                    List<KeyValue<String, String>> kvs = c.mget(cmd.subList(1, cmd.size()).toArray(new String[0]));
                    List<String> vals = new ArrayList<>();
                    for (KeyValue<String, String> kv : kvs) vals.add(kv.hasValue() ? kv.getValue() : null);
                    yield vals;
                }
                case "EXISTS" -> c.exists(arg(cmd, 1));
                case "TTL" -> c.ttl(arg(cmd, 1));
                case "STRLEN" -> c.strlen(arg(cmd, 1));
                case "TYPE" -> c.type(arg(cmd, 1));
                case "HGET" -> c.hget(arg(cmd, 1), arg(cmd, 2));
                case "HGETALL" -> c.hgetall(arg(cmd, 1));
                case "SMEMBERS" -> c.smembers(arg(cmd, 1));
                case "LRANGE" -> c.lrange(arg(cmd, 1), Long.parseLong(arg(cmd, 2)), Long.parseLong(arg(cmd, 3)));
                case "SET" -> {
                    if (cmd.size() >= 5 && cmd.get(3).equalsIgnoreCase("EX")) yield c.setex(arg(cmd, 1), Long.parseLong(cmd.get(4)), arg(cmd, 2));
                    yield c.set(arg(cmd, 1), arg(cmd, 2));
                }
                case "DEL" -> c.del(cmd.subList(1, cmd.size()).toArray(new String[0]));
                case "INCR" -> c.incr(arg(cmd, 1));
                case "DECR" -> c.decr(arg(cmd, 1));
                case "EXPIRE" -> c.expire(arg(cmd, 1), Long.parseLong(arg(cmd, 2)));
                case "HSET" -> c.hset(arg(cmd, 1), arg(cmd, 2), arg(cmd, 3));
                case "LPUSH" -> c.lpush(arg(cmd, 1), arg(cmd, 2));
                case "RPUSH" -> c.rpush(arg(cmd, 1), arg(cmd, 2));
                case "SADD" -> c.sadd(arg(cmd, 1), arg(cmd, 2));
                default -> throw ApiException.badRequest("COMMAND_NOT_ALLOWED", "Command not allowed: " + name);
            };
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("INVALID_ARGUMENT", "Numeric argument expected");
        } catch (RedisConnectionException | RedisCommandTimeoutException e) {
            evict(s.id());
            throw new ConnectivityException("Redis unavailable: " + e.getMessage(), e);
        } catch (RedisException e) {
            throw ApiException.badRequest("DB_ERROR", "Redis error: " + e.getMessage());
        }
    }

    private static String arg(List<String> cmd, int i) {
        if (i >= cmd.size()) throw ApiException.badRequest("INVALID_ARGUMENT", "Missing command argument");
        return cmd.get(i);
    }
}
