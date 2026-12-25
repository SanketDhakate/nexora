package com.infralio.platform.gateway;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Batches gateway request logs so the hot path never waits on an INSERT. Drops (not blocks) when saturated. */
@Component
public class RequestLogWriter {
    private final LinkedBlockingQueue<Object[]> queue = new LinkedBlockingQueue<>(20_000);
    private final JdbcTemplate jdbc;

    public RequestLogWriter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void log(UUID org, UUID project, UUID keyId, String method, String path, int status, int latencyMs, String ip) {
        queue.offer(new Object[]{org, project, keyId, method, path.length() > 300 ? path.substring(0, 300) : path, status, latencyMs, ip});
    }

    @Scheduled(fixedDelay = 1000)
    public void flush() {
        List<Object[]> batch = new ArrayList<>();
        queue.drainTo(batch, 2000);
        if (batch.isEmpty()) return;
        try {
            jdbc.batchUpdate("INSERT INTO api_request_logs (organization_id, project_id, api_key_id, method, path, status, latency_ms, ip_address) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", batch);
        } catch (RuntimeException e) {
            // observability must never take the gateway down
        }
    }
}
