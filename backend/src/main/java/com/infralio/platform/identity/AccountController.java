package com.infralio.platform.identity;

import com.infralio.platform.common.*;
import jakarta.validation.constraints.NotBlank;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Authenticated account security: MFA and active sessions. */
@RestController
@RequestMapping("/api/v1/account")
public class AccountController {
    public record CodeRequest(@NotBlank String code) {}
    public record DisableRequest(String password, @NotBlank String code) {}
    private final MfaService mfa;
    private final AuthService auth;
    private final JdbcTemplate jdbc;

    public AccountController(MfaService mfa, AuthService auth, JdbcTemplate jdbc) { this.mfa = mfa; this.auth = auth; this.jdbc = jdbc; }

    @GetMapping("/security")
    public Map<String, Object> security(Authentication a) {
        UUID uid = CurrentUser.id(a);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mfaEnabled", mfa.enabled(uid));
        m.put("hasPassword", jdbc.queryForObject("SELECT password_hash IS NOT NULL FROM users WHERE id = ?", Boolean.class, uid));
        m.put("oauthProviders", jdbc.queryForList("SELECT provider FROM oauth_identities WHERE user_id = ?", String.class, uid));
        return m;
    }

    @PostMapping("/mfa/setup")
    public Map<String, Object> setup(Authentication a) { return mfa.setup(CurrentUser.id(a), auth.me(CurrentUser.id(a)).email()); }

    @PostMapping("/mfa/enable")
    public Map<String, Object> enable(@RequestBody CodeRequest r, Authentication a) { return mfa.enable(CurrentUser.id(a), r.code()); }

    @PostMapping("/mfa/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@RequestBody DisableRequest r, Authentication a) { mfa.disable(CurrentUser.id(a), r.password(), r.code()); }

    @GetMapping("/sessions")
    public List<Map<String, Object>> sessions(Authentication a) {
        return Rows.list(jdbc, """
                SELECT family_id AS id, max(user_agent) AS "userAgent", min(created_at) AS "createdAt", max(created_at) AS "lastUsedAt"
                FROM refresh_tokens WHERE user_id = ? AND expires_at > now() AND family_id IN
                  (SELECT family_id FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL AND expires_at > now())
                GROUP BY family_id ORDER BY max(created_at) DESC""", CurrentUser.id(a), CurrentUser.id(a));
    }

    @DeleteMapping("/sessions/{familyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID familyId, Authentication a) {
        jdbc.update("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = ? AND family_id = ? AND revoked_at IS NULL", CurrentUser.id(a), familyId);
    }
}
