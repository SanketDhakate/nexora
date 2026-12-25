package com.infralio.platform.projectauth;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import com.infralio.platform.org.Role;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.stereotype.Service;

/**
 * Authentication-as-a-service for a project's own end users. Separate population from console users. Project-user JWTs are
 * HS256, signed with a key derived per project (HMAC of the platform secret + project id) so a token minted for one project
 * can never verify for another, and aud = project id.
 */
@Service
public class ProjectAuthService {
    public record Credentials(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(min = 8, max = 128) String password, @Size(max = 120) String displayName) {}
    private static final int MAX_FAILS = 5;
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final InfralioProperties props;
    private final ProjectAccess access;
    private final AuditService audit;
    private final String dummy;

    public ProjectAuthService(JdbcTemplate jdbc, PasswordEncoder encoder, InfralioProperties props, ProjectAccess access, AuditService audit) {
        this.jdbc = jdbc; this.encoder = encoder; this.props = props; this.access = access; this.audit = audit;
        this.dummy = encoder.encode(Tokens.random(12));
    }

    private javax.crypto.SecretKey key(UUID project) {
        try {
            var mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(props.jwt().secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return new javax.crypto.spec.SecretKeySpec(mac.doFinal(("project-user:" + project).getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private String token(UUID org, UUID project, UUID userId, String email) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("infralio-project-auth").audience(List.of(project.toString())).subject(userId.toString())
                .claim("email", email).claim("org", org.toString()).issuedAt(now).expiresAt(now.plus(Duration.ofHours(1))).build();
        var enc = new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(key(project)));
        return enc.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    public Map<String, Object> signUp(UUID org, UUID project, Credentials c) {
        String email = c.email().trim().toLowerCase(Locale.ROOT);
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO project_users (id, organization_id, project_id, email, password_hash, display_name) VALUES (?, ?, ?, ?, ?, ?)", id, org, project, email, encoder.encode(c.password()), c.displayName());
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        }
        return Map.of("accessToken", token(org, project, id, email), "expiresInSeconds", 3600, "user", Map.of("id", id, "email", email));
    }

    public Map<String, Object> signIn(UUID org, UUID project, Credentials c) {
        String email = c.email().trim().toLowerCase(Locale.ROOT);
        Map<String, Object> u = Rows.one(jdbc, "SELECT id, password_hash AS hash, failed_logins AS fails, locked_until AS \"lockedUntil\" FROM project_users WHERE project_id = ? AND email = ?", project, email);
        if (u == null) { encoder.matches(c.password(), dummy); throw ApiException.unauthorized("Invalid email or password"); }
        if (u.get("lockedUntil") instanceof Instant t && t.isAfter(Instant.now())) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ACCOUNT_LOCKED", "Too many failed attempts. Try again later.");
        UUID id = (UUID) u.get("id");
        if (!encoder.matches(c.password(), (String) u.get("hash"))) {
            int fails = ((Number) u.get("fails")).intValue() + 1;
            if (fails >= MAX_FAILS) jdbc.update("UPDATE project_users SET failed_logins = 0, locked_until = now() + interval '15 minutes' WHERE id = ?", id);
            else jdbc.update("UPDATE project_users SET failed_logins = ? WHERE id = ?", fails, id);
            throw ApiException.unauthorized("Invalid email or password");
        }
        jdbc.update("UPDATE project_users SET failed_logins = 0, locked_until = NULL WHERE id = ?", id);
        return Map.of("accessToken", token(org, project, id, email), "expiresInSeconds", 3600, "user", Map.of("id", id, "email", email));
    }

    /** Verify a project-user token. Requires the project API key scope auth:users on the data plane. */
    public Map<String, Object> verify(UUID project, String tokenValue) {
        try {
            NimbusJwtDecoder dec = NimbusJwtDecoder.withSecretKey(key(project)).macAlgorithm(MacAlgorithm.HS256).build();
            Jwt jwt = dec.decode(tokenValue);
            if (!"infralio-project-auth".equals(jwt.getClaimAsString(JwtClaimNames.ISS)) || jwt.getAudience() == null || !jwt.getAudience().contains(project.toString())) {
                throw ApiException.unauthorized("Invalid token");
            }
            UUID uid = UUID.fromString(jwt.getSubject());
            Integer exists = jdbc.queryForObject("SELECT count(*) FROM project_users WHERE id = ? AND project_id = ?", Integer.class, uid, project);
            if (exists == null || exists == 0) throw ApiException.unauthorized("Invalid token");
            return Map.of("valid", true, "userId", uid, "email", jwt.getClaimAsString("email"));
        } catch (JwtException | IllegalArgumentException e) {
            throw ApiException.unauthorized("Invalid token");
        }
    }

    // ---- console management ----
    public List<Map<String, Object>> list(UUID org, UUID project, UUID uid) {
        access.require(org, project, uid, Role.DEVELOPER);
        return Rows.list(jdbc, "SELECT id, email, display_name AS \"displayName\", locked_until AS \"lockedUntil\", created_at AS \"createdAt\" FROM project_users WHERE organization_id = ? AND project_id = ? ORDER BY created_at DESC LIMIT 500", org, project);
    }

    public void delete(UUID org, UUID project, UUID uid, UUID userId) {
        access.require(org, project, uid, Role.ADMIN);
        if (jdbc.update("DELETE FROM project_users WHERE id = ? AND organization_id = ? AND project_id = ?", userId, org, project) == 0) throw ApiException.notFound("User");
        audit.record(org, uid, "project_user.delete", "project_user", userId.toString(), Map.of());
    }
}
