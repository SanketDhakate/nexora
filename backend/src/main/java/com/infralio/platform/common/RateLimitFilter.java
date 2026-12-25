package com.infralio.platform.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Throttles unauthenticated auth endpoints per client address (credential stuffing / brute force). */
@Component
public class RateLimitFilter extends OncePerRequestFilter {
    private final FixedWindowRateLimiter limiter;

    public RateLimitFilter(InfralioProperties props) {
        this.limiter = new FixedWindowRateLimiter(props.rateLimit().authPerMinute(), 60_000);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/v1/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        // remoteAddr only: X-Forwarded-For is client-controlled unless a trusted proxy rewrites it
        // (configure server.forward-headers-strategy when deployed behind one).
        if (!limiter.tryAcquire(req.getRemoteAddr(), System.currentTimeMillis())) {
            res.setStatus(429);
            res.setHeader("Retry-After", "60");
            res.setContentType("application/problem+json");
            res.getWriter().write("{\"status\":429,\"code\":\"RATE_LIMITED\",\"detail\":\"Too many requests\"}");
            return;
        }
        chain.doFilter(req, res);
    }
}
