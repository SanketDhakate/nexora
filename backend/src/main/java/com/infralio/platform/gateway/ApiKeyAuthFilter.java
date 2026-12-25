package com.infralio.platform.gateway;

import com.infralio.platform.common.FixedWindowRateLimiter;
import com.infralio.platform.common.InfralioProperties;
import com.infralio.platform.common.UsageService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Authenticates the data plane (/data/**, /mcp) with project API keys, rate-limits per key, logs and meters every call. */
@Component
public class ApiKeyAuthFilter extends OncePerRequestFilter {
    public static final String ATTR = "infralio.apiPrincipal";
    private final JdbcTemplate jdbc;
    private final ApiKeyAuthenticator authenticator;
    private final UsageService usage;
    private final RequestLogWriter logs;
    private final FixedWindowRateLimiter limiter;
    private final ConcurrentHashMap<UUID, Long> lastTouched = new ConcurrentHashMap<>();

    public ApiKeyAuthFilter(JdbcTemplate jdbc, ApiKeyAuthenticator authenticator, UsageService usage, RequestLogWriter logs, InfralioProperties props) {
        this.jdbc = jdbc;
        this.authenticator = authenticator;
        this.usage = usage;
        this.logs = logs;
        this.limiter = new FixedWindowRateLimiter(props.gateway().perKeyPerMinute(), 60_000);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest r) {
        String p = r.getRequestURI();
        return !(p.startsWith("/data/") || p.equals("/mcp"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        Optional<ApiPrincipal> auth = authenticator.authenticate(extract(req));
        if (auth.isEmpty()) { reject(res, 401, "UNAUTHORIZED", "Missing, invalid, revoked or expired API key"); return; }
        ApiPrincipal p = auth.get();
        if (!limiter.tryAcquire(p.keyId().toString(), System.currentTimeMillis())) {
            res.setHeader("Retry-After", "60");
            reject(res, 429, "RATE_LIMITED", "API key rate limit exceeded");
            return;
        }
        req.setAttribute(ATTR, p);
        long t0 = System.nanoTime();
        try {
            chain.doFilter(req, res);
        } finally {
            int ms = (int) ((System.nanoTime() - t0) / 1_000_000);
            logs.log(p.orgId(), p.projectId(), p.keyId(), req.getMethod(), req.getRequestURI(), res.getStatus(), ms, req.getRemoteAddr());
            usage.add(p.orgId(), p.projectId(), "api_requests", 1);
            touch(p.keyId());
        }
    }

    private void touch(UUID keyId) {
        long now = System.currentTimeMillis();
        Long last = lastTouched.get(keyId);
        if (last != null && now - last < 60_000) return;
        lastTouched.put(keyId, now);
        try { jdbc.update("UPDATE api_keys SET last_used_at = now() WHERE id = ?", keyId); } catch (RuntimeException ignored) { /* best effort */ }
    }

    static String extract(HttpServletRequest r) {
        String h = r.getHeader("Authorization");
        if (h != null && h.regionMatches(true, 0, "Bearer ", 0, 7)) return h.substring(7).trim();
        String x = r.getHeader("X-API-Key");
        return x == null ? null : x.trim();
    }

    private static void reject(HttpServletResponse res, int status, String code, String detail) throws IOException {
        res.setStatus(status);
        res.setContentType("application/problem+json");
        res.getWriter().write("{\"status\":" + status + ",\"code\":\"" + code + "\",\"detail\":\"" + detail + "\"}");
    }
}
