package com.infralio.platform.identity;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.ApiException;
import com.infralio.platform.common.Tokens;
import com.infralio.platform.identity.AuthDtos.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.infralio.platform.common.InfralioProperties;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int MAX_FAILED_LOGINS = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    // Pre-computed hash so unknown-email logins cost the same as wrong-password ones (timing equalisation).
    private final String dummyHash;

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final AuditService audit;
    private final MailPort mail;
    private final JdbcTemplate jdbc;
    private final InfralioProperties props;
    private final MfaService mfa;

    public AuthService(UserRepository users, RefreshTokenRepository refreshTokens, PasswordEncoder encoder, JwtService jwt,
                       AuditService audit, MailPort mail, JdbcTemplate jdbc, InfralioProperties props, MfaService mfa) {
        this.mfa = mfa;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.jwt = jwt;
        this.audit = audit;
        this.mail = mail;
        this.jdbc = jdbc;
        this.props = props;
        this.dummyHash = encoder.encode(Tokens.random(16));
    }

    static String normalizeEmail(String email) { return email.trim().toLowerCase(Locale.ROOT); }

    @Transactional
    public AuthResponse register(RegisterRequest req, String userAgent) {
        String email = normalizeEmail(req.email());
        if (users.existsByEmail(email)) throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        User user;
        try {
            user = users.saveAndFlush(new User(email, encoder.encode(req.password()), req.displayName().trim()));
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        }
        audit.record(null, user.getId(), "auth.register", "user", user.getId().toString(), Map.of());
        return issue(user, UUID.randomUUID(), userAgent);
    }

    // noRollbackFor: failed-attempt counters must persist even though we throw.
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse login(LoginRequest req, String userAgent) {
        User user = users.findByEmail(normalizeEmail(req.email())).orElse(null);
        if (user == null) {
            encoder.matches(req.password(), dummyHash);
            throw invalidCredentials();
        }
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(Instant.now())) {
            throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "ACCOUNT_LOCKED",
                    "Too many failed attempts. Try again later.");
        }
        boolean ok = user.isActive() && user.getPasswordHash() != null && encoder.matches(req.password(), user.getPasswordHash());
        if (ok && mfa.enabled(user.getId())) {
            if (req.totpCode() == null || req.totpCode().isBlank())
                throw ApiException.unauthorized("MFA_REQUIRED");   // password verified; client must resend with totpCode
            ok = mfa.verifyLogin(user.getId(), req.totpCode());     // wrong codes count toward lockout like wrong passwords
        }
        if (!ok) {
            int fails = user.getFailedLogins() + 1;
            user.setFailedLogins(fails);
            if (fails >= MAX_FAILED_LOGINS) {
                user.setLockedUntil(Instant.now().plus(LOCK_DURATION));
                user.setFailedLogins(0);
            }
            users.save(user);
            audit.record(null, user.getId(), "auth.login_failed", "user", user.getId().toString(), Map.of());
            throw invalidCredentials();
        }
        user.setFailedLogins(0);
        user.setLockedUntil(null);
        users.save(user);
        audit.record(null, user.getId(), "auth.login", "user", user.getId().toString(), Map.of());
        return issue(user, UUID.randomUUID(), userAgent);
    }

    // noRollbackFor: family revocation on token reuse must commit.
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse refresh(String rawToken, String userAgent) {
        RefreshToken old = refreshTokens.findByTokenHash(Tokens.sha256Hex(rawToken))
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        if (old.isRevoked()) {
            // Reuse of a rotated token => assume theft, kill the whole family.
            refreshTokens.revokeFamily(old.getFamilyId());
            throw ApiException.unauthorized("Invalid refresh token");
        }
        if (old.isExpired()) throw ApiException.unauthorized("Refresh token expired");
        User user = users.findById(old.getUserId()).filter(User::isActive)
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        old.revoke();
        refreshTokens.save(old);
        return issue(user, old.getFamilyId(), userAgent);
    }

    @Transactional
    public void logout(String rawToken) {
        refreshTokens.findByTokenHash(Tokens.sha256Hex(rawToken)).ifPresent(t -> {
            refreshTokens.revokeFamily(t.getFamilyId());
        });
    }

    /** Always succeeds from the caller's view so the endpoint cannot be used to enumerate accounts. */
    @Transactional
    public void requestPasswordReset(String emailRaw) {
        users.findByEmail(normalizeEmail(emailRaw)).filter(User::isActive).ifPresent(user -> {
            String token = Tokens.random(32);
            jdbc.update("INSERT INTO password_reset_tokens (user_id, token_hash, expires_at) VALUES (?, ?, ?)",
                    user.getId(), Tokens.sha256Hex(token), java.sql.Timestamp.from(Instant.now().plus(Duration.ofMinutes(30))));
            String resetUrl = props.consoleUrl().replaceFirst("/+$", "") + "/forgot-password#token=" + token;
            try {
                mail.send(user.getEmail(), "Reset your Infralio password",
                        "Open this link within 30 minutes to reset your password:\n\n" + resetUrl
                                + "\n\nIf you did not request a password reset, you can ignore this email.");
            } catch (MailException e) {
                // Keep the public response identical for existing and unknown accounts.
                log.warn("Password reset email delivery failed ({})", e.getClass().getSimpleName());
            }
            audit.record(null, user.getId(), "auth.password_reset_requested", "user", user.getId().toString(), Map.of());
        });
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest req) {
        String hash = Tokens.sha256Hex(req.token());
        // Atomic single-use claim: only one concurrent request can flip used_at.
        UUID userId = jdbc.query("""
                UPDATE password_reset_tokens SET used_at = now()
                WHERE token_hash = ? AND used_at IS NULL AND expires_at > now() RETURNING user_id""",
                rs -> rs.next() ? rs.getObject("user_id", UUID.class) : null, hash);
        if (userId == null) throw ApiException.badRequest("INVALID_RESET_TOKEN", "Reset token is invalid or expired");
        User user = users.findById(userId).orElseThrow(() -> ApiException.badRequest("INVALID_RESET_TOKEN", "Reset token is invalid or expired"));
        user.setPasswordHash(encoder.encode(req.newPassword()));
        user.setFailedLogins(0);
        user.setLockedUntil(null);
        users.save(user);
        refreshTokens.revokeAllForUser(userId);   // sign out every session
        audit.record(null, userId, "auth.password_reset", "user", userId.toString(), Map.of());
    }

    public UserView me(UUID userId) {
        User u = users.findById(userId).orElseThrow(() -> ApiException.unauthorized("Unknown user"));
        return new UserView(u.getId(), u.getEmail(), u.getDisplayName());
    }

    /** Used by OAuth sign-in after the identity provider has authenticated the user. */
    @Transactional
    public AuthResponse issueFor(UUID userId, String userAgent) {
        User user = users.findById(userId).filter(User::isActive).orElseThrow(() -> ApiException.unauthorized("Unknown user"));
        audit.record(null, userId, "auth.login_oauth", "user", userId.toString(), Map.of());
        return issue(user, UUID.randomUUID(), userAgent);
    }

    private AuthResponse issue(User user, UUID family, String userAgent) {
        String raw = Tokens.random(48);
        refreshTokens.save(new RefreshToken(user.getId(), Tokens.sha256Hex(raw), family,
                Instant.now().plus(Duration.ofDays(props.jwt().refreshTtlDays())), userAgent));
        return new AuthResponse(jwt.issueAccessToken(user.getId()), raw, jwt.accessTtl().toSeconds(),
                new UserView(user.getId(), user.getEmail(), user.getDisplayName()));
    }

    private static ApiException invalidCredentials() { return ApiException.unauthorized("Invalid email or password"); }
}
