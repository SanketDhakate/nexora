package com.infralio.platform.router;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infralio.platform.common.*;
import com.infralio.platform.databases.*;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Smart Data Router. First enabled rule (by priority) whose operation + target glob match wins.
 * Reads: optional cache, one retry on the primary, then failover to the fallback connection.
 * Writes: never retried, never failed over, and they invalidate cached reads for the target.
 * The router never copies or migrates data between connections.
 */
@Service
public class RouterService {
    public record Rule(UUID id, String name, int priority, String operation, String targetPattern, UUID primaryId, UUID fallbackId, int cacheTtl, int timeoutMs) {}
    public record Result(Object data, String rule, UUID connectionId, boolean cached, boolean failover, long latencyMs) {}
    public static final class Stats {
        public final LongAdder requests = new LongAdder(), errors = new LongAdder(), failovers = new LongAdder(), cacheHits = new LongAdder(), totalMs = new LongAdder();
    }
    private record CachedRules(List<Rule> rules, long loadedAt) {}

    private final JdbcTemplate jdbc;
    private final ConnectionService connections;
    private final AdapterRegistry adapters;
    private final ResultCache cache;
    private final ObjectMapper mapper;
    private final UsageService usage;
    private final MeterRegistry meters;
    private final ConcurrentHashMap<UUID, CachedRules> ruleCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Stats> stats = new ConcurrentHashMap<>();

    public RouterService(JdbcTemplate jdbc, ConnectionService connections, AdapterRegistry adapters, ResultCache cache, ObjectMapper mapper,
                         UsageService usage, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.connections = connections;
        this.adapters = adapters;
        this.cache = cache;
        this.mapper = mapper;
        this.usage = usage;
        this.meters = meters;
    }

    public void invalidateRules(UUID projectId) { ruleCache.remove(projectId); }

    List<Rule> rules(UUID orgId, UUID projectId) {
        long now = System.currentTimeMillis();
        CachedRules c = ruleCache.get(projectId);
        if (c != null && now - c.loadedAt() < 5000) return c.rules();
        List<Rule> l = jdbc.query("""
                SELECT id, name, priority, operation, target_pattern, primary_connection_id, fallback_connection_id, cache_ttl_seconds, timeout_ms
                FROM routing_rules WHERE organization_id = ? AND project_id = ? AND enabled ORDER BY priority, created_at""",
                (rs, i) -> new Rule(rs.getObject("id", UUID.class), rs.getString("name"), rs.getInt("priority"), rs.getString("operation"),
                        rs.getString("target_pattern"), rs.getObject("primary_connection_id", UUID.class), rs.getObject("fallback_connection_id", UUID.class),
                        rs.getInt("cache_ttl_seconds"), rs.getInt("timeout_ms")), orgId, projectId);
        ruleCache.put(projectId, new CachedRules(l, now));
        return l;
    }

    public static boolean globMatches(String glob, String value) {
        StringBuilder re = new StringBuilder();
        for (char ch : glob.toCharArray()) {
            switch (ch) {
                case '*' -> re.append(".*");
                case '?' -> re.append('.');
                default -> re.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return Pattern.matches(re.toString(), value == null ? "" : value);
    }

    public static Optional<Rule> match(List<Rule> rules, String target, boolean read) {
        String op = read ? "READ" : "WRITE";
        return rules.stream().filter(r -> (r.operation().equals("ANY") || r.operation().equals(op)) && globMatches(r.targetPattern(), target)).findFirst();
    }

    public Result execute(UUID orgId, UUID projectId, DbRequest req) {
        boolean read = req.isRead();
        String target = req.target() != null ? req.target() : (req.command() != null && req.command().size() > 1 ? req.command().get(1) : "");
        Rule rule = match(rules(orgId, projectId), target, read)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NO_ROUTE", "No routing rule matches this " + (read ? "read" : "write") + " on '" + target + "'"));
        Stats st = stats.computeIfAbsent(rule.id(), k -> new Stats());
        st.requests.increment();
        long t0 = System.nanoTime();
        Timer.Sample sample = Timer.start(meters);
        String key = null;
        try {
            if (read && rule.cacheTtl() > 0) {
                key = ResultCache.prefix(projectId, target) + rule.id() + "|" + Tokens.sha256Hex(mapper.writeValueAsString(req));
                Object hit = cache.get(key, System.currentTimeMillis());
                if (hit != null) {
                    st.cacheHits.increment();
                    usage.add(orgId, projectId, "cache_hits", 1);
                    meters.counter("infralio.router.requests", "result", "cache_hit").increment();
                    return new Result(hit, rule.name(), rule.primaryId(), true, false, (System.nanoTime() - t0) / 1_000_000);
                }
                usage.add(orgId, projectId, "cache_misses", 1);
            }
            boolean failover = false;
            Object data;
            UUID used = rule.primaryId();
            try {
                data = run(orgId, projectId, rule.primaryId(), req, rule.timeoutMs(), read);
            } catch (ConnectivityException primaryDown) {
                if (!read || rule.fallbackId() == null) throw primaryDown;
                failover = true;
                st.failovers.increment();
                meters.counter("infralio.router.requests", "result", "failover").increment();
                used = rule.fallbackId();
                data = run(orgId, projectId, rule.fallbackId(), req, rule.timeoutMs(), true);
            }
            if (!read) cache.invalidate(projectId, target);
            else if (key != null && !failover) cache.put(key, data, rule.cacheTtl(), System.currentTimeMillis());
            meters.counter("infralio.router.requests", "result", "ok").increment();
            return new Result(data, rule.name(), used, false, failover, (System.nanoTime() - t0) / 1_000_000);
        } catch (ConnectivityException e) {
            st.errors.increment();
            meters.counter("infralio.router.requests", "result", "error").increment();
            throw new ApiException(HttpStatus.BAD_GATEWAY, "DB_UNAVAILABLE", e.getMessage());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw ApiException.badRequest("INVALID_REQUEST", "Request could not be serialized");
        } finally {
            long ms = (System.nanoTime() - t0) / 1_000_000;
            st.totalMs.add(ms);
            sample.stop(meters.timer("infralio.router.latency"));
        }
    }

    /** Reads get one retry on the same connection (transient blips); writes are attempted exactly once. */
    private Object run(UUID orgId, UUID projectId, UUID connectionId, DbRequest req, int timeoutMs, boolean read) {
        ConnectionSpec spec = connections.spec(orgId, projectId, connectionId);
        DatabaseAdapter adapter = adapters.forEngine(spec.engine());
        try {
            return adapter.execute(spec, req, timeoutMs);
        } catch (ConnectivityException first) {
            if (!read) throw first;
            return adapter.execute(spec, req, timeoutMs);
        }
    }

    public Map<UUID, Map<String, Object>> statsSnapshot(Collection<UUID> ruleIds) {
        Map<UUID, Map<String, Object>> out = new HashMap<>();
        for (UUID id : ruleIds) {
            Stats s = stats.get(id);
            long n = s == null ? 0 : s.requests.sum();
            out.put(id, Map.of("requests", n, "errors", s == null ? 0 : s.errors.sum(), "failovers", s == null ? 0 : s.failovers.sum(),
                    "cacheHits", s == null ? 0 : s.cacheHits.sum(), "avgLatencyMs", n == 0 ? 0 : s.totalMs.sum() / n));
        }
        return out;
    }
}
