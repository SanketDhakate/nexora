package com.infralio.platform.common;

import jakarta.annotation.PreDestroy;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Counters are buffered in memory and flushed as monthly upserts into usage_records. */
@Service
public class UsageService {
    public static final String MONTH_START = "(date_trunc('month', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC')";
    private record Key(UUID org, UUID project, String metric) {}

    private final JdbcTemplate jdbc;
    private final ConcurrentHashMap<Key, LongAdder> pending = new ConcurrentHashMap<>();

    public UsageService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void add(UUID org, UUID project, String metric, long delta) {
        pending.computeIfAbsent(new Key(org, project, metric), k -> new LongAdder()).add(delta);
    }

    /** Gauges (e.g. storage_bytes) overwrite the month's value. */
    public void set(UUID org, UUID project, String metric, long value) {
        jdbc.update("INSERT INTO usage_records (organization_id, project_id, metric, quantity, period_start) VALUES (?, ?, ?, ?, " + MONTH_START + ") "
                + "ON CONFLICT (organization_id, project_id, metric, period_start) DO UPDATE SET quantity = EXCLUDED.quantity, recorded_at = now()",
                org, project, metric, Math.max(0, value));
    }

    @Scheduled(fixedDelay = 10_000)
    @PreDestroy
    public void flush() {
        pending.forEach((k, adder) -> {
            long v = adder.sumThenReset();
            if (v <= 0) return;
            try {
                jdbc.update("INSERT INTO usage_records (organization_id, project_id, metric, quantity, period_start) VALUES (?, ?, ?, ?, " + MONTH_START + ") "
                        + "ON CONFLICT (organization_id, project_id, metric, period_start) DO UPDATE SET quantity = usage_records.quantity + EXCLUDED.quantity, recorded_at = now()",
                        k.org(), k.project(), k.metric(), v);
            } catch (RuntimeException e) {
                adder.add(v);   // keep for the next flush
            }
        });
    }

    public long monthly(UUID org, String metric) {
        Long n = jdbc.queryForObject("SELECT COALESCE(sum(quantity), 0) FROM usage_records WHERE organization_id = ? AND metric = ? AND period_start >= " + MONTH_START,
                Long.class, org, metric);
        return n == null ? 0 : n;
    }
}
