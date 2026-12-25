package com.infralio.platform.identity;

import com.infralio.platform.audit.AuditService;
import com.infralio.platform.common.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MfaService {
    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final PasswordEncoder encoder;
    private final AuditService audit;

    public MfaService(JdbcTemplate jdbc, CryptoService crypto, PasswordEncoder encoder, AuditService audit) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.encoder = encoder;
        this.audit = audit;
    }

    private static byte[] aad(UUID uid) { return ("mfa:" + uid).getBytes(StandardCharsets.UTF_8); }

    public boolean enabled(UUID uid) {
        Boolean b = jdbc.queryForObject("SELECT mfa_enabled FROM users WHERE id = ?", Boolean.class, uid);
        return Boolean.TRUE.equals(b);
    }

    @Transactional
    public Map<String, Object> setup(UUID uid, String email) {
        if (enabled(uid)) throw ApiException.conflict("MFA_ALREADY_ENABLED", "MFA is already enabled");
        byte[] secret = Totp.newSecret();
        jdbc.update("UPDATE users SET mfa_secret_enc = ?, mfa_last_step = NULL WHERE id = ?", crypto.encrypt(secret, aad(uid)), uid);
        String b32 = Totp.base32(secret);
        String uri = "otpauth://totp/Infralio:" + java.net.URLEncoder.encode(email, StandardCharsets.UTF_8) + "?secret=" + b32 + "&issuer=Infralio&algorithm=SHA1&digits=6&period=30";
        return Map.of("secret", b32, "otpauthUri", uri);
    }

    @Transactional
    public Map<String, Object> enable(UUID uid, String code) {
        if (enabled(uid)) throw ApiException.conflict("MFA_ALREADY_ENABLED", "MFA is already enabled");
        if (!verifyTotp(uid, code)) throw ApiException.badRequest("INVALID_CODE", "Invalid verification code");
        jdbc.update("UPDATE users SET mfa_enabled = TRUE WHERE id = ?", uid);
        List<String> codes = new ArrayList<>();
        jdbc.update("DELETE FROM mfa_recovery_codes WHERE user_id = ?", uid);
        for (int i = 0; i < 8; i++) {
            String c = Tokens.random(6);
            codes.add(c);
            jdbc.update("INSERT INTO mfa_recovery_codes (user_id, code_hash) VALUES (?, ?)", uid, Tokens.sha256Hex(c));
        }
        audit.record(null, uid, "auth.mfa_enabled", "user", uid.toString(), Map.of());
        return Map.of("recoveryCodes", codes);
    }

    @Transactional
    public void disable(UUID uid, String password, String code) {
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, uid);
        if (hash != null && (password == null || !encoder.matches(password, hash))) throw ApiException.badRequest("INVALID_PASSWORD", "Password is incorrect");
        if (!enabled(uid)) return;
        if (!verifyLogin(uid, code)) throw ApiException.badRequest("INVALID_CODE", "Invalid verification code");
        jdbc.update("UPDATE users SET mfa_enabled = FALSE, mfa_secret_enc = NULL, mfa_last_step = NULL WHERE id = ?", uid);
        jdbc.update("DELETE FROM mfa_recovery_codes WHERE user_id = ?", uid);
        audit.record(null, uid, "auth.mfa_disabled", "user", uid.toString(), Map.of());
    }

    /** TOTP with replay protection: the accepted step must be newer than the last one used (atomic compare-and-set). */
    boolean verifyTotp(UUID uid, String code) {
        byte[] blob = jdbc.queryForObject("SELECT mfa_secret_enc FROM users WHERE id = ?", byte[].class, uid);
        if (blob == null) return false;
        long step = Totp.verify(crypto.decrypt(blob, aad(uid)), code, System.currentTimeMillis());
        if (step < 0) return false;
        return jdbc.update("UPDATE users SET mfa_last_step = ? WHERE id = ? AND (mfa_last_step IS NULL OR mfa_last_step < ?)", step, uid, step) == 1;
    }

    /** Login second factor: a TOTP code or a single-use recovery code. */
    public boolean verifyLogin(UUID uid, String code) {
        if (code == null || code.isBlank()) return false;
        String c = code.trim();
        if (c.matches("\\d{6}")) return verifyTotp(uid, c);
        return jdbc.update("UPDATE mfa_recovery_codes SET used_at = now() WHERE user_id = ? AND code_hash = ? AND used_at IS NULL", uid, Tokens.sha256Hex(c)) == 1;
    }
}
