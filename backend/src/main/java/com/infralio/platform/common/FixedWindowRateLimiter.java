package com.infralio.platform.common;

import java.util.concurrent.ConcurrentHashMap;

/** In-memory per-key fixed-window limiter. Single-node only; Phase 3 replaces it with Redis for the gateway. */
public class FixedWindowRateLimiter {
    private record Window(long startMs, int count) {}
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final int limit;
    private final long windowMs;

    public FixedWindowRateLimiter(int limit, long windowMs) {
        this.limit = limit;
        this.windowMs = windowMs;
    }

    public boolean tryAcquire(String key, long nowMs) {
        boolean[] allowed = {false};
        windows.compute(key, (k, w) -> {
            if (w == null || nowMs - w.startMs() >= windowMs) {
                allowed[0] = true;
                return new Window(nowMs, 1);
            }
            if (w.count() < limit) {
                allowed[0] = true;
                return new Window(w.startMs(), w.count() + 1);
            }
            return w;
        });
        if (windows.size() > 10_000) windows.entrySet().removeIf(e -> nowMs - e.getValue().startMs() >= windowMs);
        return allowed[0];
    }
}
