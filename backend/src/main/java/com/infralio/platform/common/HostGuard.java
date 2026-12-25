package com.infralio.platform.common;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import org.springframework.stereotype.Component;

/**
 * SSRF guard for every server-side outbound connection to a user-supplied host
 * (database connections, webhooks, workflow HTTP steps, uptime monitors).
 * Self-hosted installs that need internal targets set INFRALIO_ALLOW_PRIVATE_HOSTS=true.
 * Note: names are resolved at check time; a hostile DNS server could rebind afterwards.
 */
@Component
public class HostGuard {
    private final boolean allowPrivate;

    public HostGuard(InfralioProperties props) { this.allowPrivate = props.gateway().allowPrivateHosts(); }

    public void check(String host) {
        if (allowPrivate) return;
        if (host == null || host.isBlank()) throw ApiException.badRequest("INVALID_HOST", "Host is required");
        try {
            for (InetAddress a : InetAddress.getAllByName(host.trim()))
                if (isInternal(a)) throw ApiException.badRequest("HOST_NOT_ALLOWED", "Host resolves to a private or loopback address");
        } catch (UnknownHostException e) {
            throw ApiException.badRequest("HOST_UNRESOLVABLE", "Host could not be resolved");
        }
    }

    public URI checkUrl(String url) {
        URI u;
        try { u = URI.create(url); } catch (IllegalArgumentException e) { throw ApiException.badRequest("INVALID_URL", "Invalid URL"); }
        if (u.getScheme() == null || !(u.getScheme().equals("http") || u.getScheme().equals("https")) || u.getHost() == null)
            throw ApiException.badRequest("INVALID_URL", "URL must be http(s) with a host");
        check(u.getHost());
        return u;
    }

    public static boolean isInternal(InetAddress a) {
        if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isMulticastAddress()) return true;
        byte[] b = a.getAddress();
        if (b.length == 16 && (b[0] & 0xfe) == 0xfc) return true;                         // IPv6 unique local fc00::/7
        return b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;               // 100.64.0.0/10 (CGNAT)
    }
}
