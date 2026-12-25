package com.infralio.platform.realtime;

import com.infralio.platform.common.InfralioProperties;
import com.infralio.platform.common.Tokens;
import com.infralio.platform.gateway.ApiKeyAuthenticator;
import com.infralio.platform.gateway.ApiPrincipal;
import com.infralio.platform.identity.JwtService;
import com.infralio.platform.org.OrganizationMemberId;
import com.infralio.platform.org.OrganizationMemberRepository;
import com.infralio.platform.org.Role;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * /ws handshake. Two credential types:
 *  - ?apiKey=nxk_...   (server-side clients; scopes realtime:subscribe / realtime:publish)
 *  - ?token=<console JWT>&orgId=&projectId=  (console; membership checked, DEVELOPER+ may publish)
 * Browser Origin is restricted to the configured console/CORS origins (blocks cross-site WebSocket hijacking).
 */
@Configuration
@EnableWebSocket
public class RealtimeConfig implements WebSocketConfigurer {
    public record Principal(UUID orgId, UUID projectId, boolean canPublish, boolean canSubscribe, String label) {}

    private final RealtimeHandler handler;
    private final ApiKeyAuthenticator keys;
    private final JwtService jwt;
    private final OrganizationMemberRepository members;
    private final com.infralio.platform.project.ProjectRepository projects;
    private final InfralioProperties props;

    public RealtimeConfig(RealtimeHandler handler, ApiKeyAuthenticator keys, JwtService jwt, OrganizationMemberRepository members,
                          com.infralio.platform.project.ProjectRepository projects, InfralioProperties props) {
        this.handler = handler;
        this.keys = keys;
        this.jwt = jwt;
        this.members = members;
        this.projects = projects;
        this.props = props;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        List<String> origins = new ArrayList<>(props.cors().allowedOrigins());
        origins.add(props.consoleUrl());
        registry.addHandler(handler, "/ws").addInterceptors(new Auth()).setAllowedOrigins(origins.toArray(new String[0]));
    }

    private class Auth implements HandshakeInterceptor {
        @Override
        public boolean beforeHandshake(ServerHttpRequest req, ServerHttpResponse res, WebSocketHandler h, Map<String, Object> attrs) {
            if (!(req instanceof ServletServerHttpRequest sreq)) return false;
            var r = sreq.getServletRequest();
            String apiKey = r.getParameter("apiKey");
            if (apiKey == null) {
                String hdr = r.getHeader("Authorization");
                if (hdr != null && hdr.regionMatches(true, 0, "Bearer nxk_", 0, 11)) apiKey = hdr.substring(7).trim();
            }
            Principal p = null;
            if (apiKey != null) {
                Optional<ApiPrincipal> ap = keys.authenticate(apiKey);
                if (ap.isPresent()) {
                    ApiPrincipal a = ap.get();
                    p = new Principal(a.orgId(), a.projectId(), a.scopes().contains("realtime:publish"), a.scopes().contains("realtime:subscribe"), "key:" + a.keyId().toString().substring(0, 8));
                }
            } else if (r.getParameter("token") != null) {
                p = fromJwt(r.getParameter("token"), r.getParameter("orgId"), r.getParameter("projectId"));
            }
            if (p == null || !(p.canSubscribe() || p.canPublish())) { res.setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED); return false; }
            attrs.put("principal", p);
            attrs.put("clientId", Tokens.random(9));
            return true;
        }

        private Principal fromJwt(String token, String orgId, String projectId) {
            try {
                Jwt j = jwt.decoder().decode(token);
                UUID user = UUID.fromString(j.getSubject());
                UUID org = UUID.fromString(orgId), project = UUID.fromString(projectId);
                var m = members.findById(new OrganizationMemberId(org, user));
                if (m.isEmpty() || projects.findByIdAndOrganizationId(project, org).isEmpty()) return null;
                return new Principal(org, project, m.get().getRole().atLeast(Role.DEVELOPER), true, "user:" + user.toString().substring(0, 8));
            } catch (RuntimeException e) {
                return null;
            }
        }

        @Override public void afterHandshake(ServerHttpRequest q, ServerHttpResponse s, WebSocketHandler h, Exception e) { }
    }
}
