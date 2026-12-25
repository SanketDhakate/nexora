package com.infralio.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.infralio.platform.identity.MailPort;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class AuthFlowTest extends AbstractIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @MockitoBean MailPort mail;

    @Test
    void registerLoginAndMe() throws Exception {
        var u = newUser();
        get("/api/v1/me", u.get("accessToken")).andExpect(status().isOk()).andExpect(jsonPath("$.email").value(u.get("email")));
        post("/api/v1/auth/login", null, Map.of("email", u.get("email"), "password", PASSWORD)).andExpect(status().isOk());
    }

    @Test
    void passwordsAreStoredHashedOnly() throws Exception {
        var u = newUser();
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, u.get("email"));
        assertNotEquals(PASSWORD, hash);
        assertTrue(hash.startsWith("$2"));
    }

    @Test
    void duplicateEmailRejectedCaseInsensitively() throws Exception {
        var u = newUser();
        post("/api/v1/auth/register", null, Map.of("email", u.get("email").toUpperCase(), "password", PASSWORD, "displayName", "X"))
                .andExpect(status().isConflict());
    }

    @Test
    void weakPasswordAndBadEmailRejected() throws Exception {
        post("/api/v1/auth/register", null, Map.of("email", "a@example.com", "password", "short", "displayName", "X"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        post("/api/v1/auth/register", null, Map.of("email", "not-an-email", "password", PASSWORD, "displayName", "X"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void wrongPasswordAndUnknownUserGetSameError() throws Exception {
        var u = newUser();
        String a = post("/api/v1/auth/login", null, Map.of("email", u.get("email"), "password", "wrong-password-1"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        String b = post("/api/v1/auth/login", null, Map.of("email", "nobody@example.com", "password", "wrong-password-1"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        assertEquals(a, b);
    }

    @Test
    void accountLocksAfterRepeatedFailures() throws Exception {
        var u = newUser();
        for (int i = 0; i < 5; i++)
            post("/api/v1/auth/login", null, Map.of("email", u.get("email"), "password", "wrong-password-1")).andExpect(status().isUnauthorized());
        post("/api/v1/auth/login", null, Map.of("email", u.get("email"), "password", PASSWORD)).andExpect(status().isTooManyRequests());
    }

    @Test
    void refreshRotatesAndReuseRevokesFamily() throws Exception {
        var u = newUser();
        JsonNode r1 = body(post("/api/v1/auth/refresh", null, Map.of("refreshToken", u.get("refreshToken"))).andExpect(status().isOk()));
        String second = r1.get("refreshToken").asText();
        assertNotEquals(u.get("refreshToken"), second);
        // replaying the first (rotated) token is treated as theft
        post("/api/v1/auth/refresh", null, Map.of("refreshToken", u.get("refreshToken"))).andExpect(status().isUnauthorized());
        // ...and the whole family is dead, including the newest token
        post("/api/v1/auth/refresh", null, Map.of("refreshToken", second)).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesRefreshToken() throws Exception {
        var u = newUser();
        post("/api/v1/auth/logout", null, Map.of("refreshToken", u.get("refreshToken"))).andExpect(status().isNoContent());
        post("/api/v1/auth/refresh", null, Map.of("refreshToken", u.get("refreshToken"))).andExpect(status().isUnauthorized());
    }

    @Test
    void passwordResetIsSingleUseAndRevokesSessions() throws Exception {
        var u = newUser();
        post("/api/v1/auth/password-reset/request", null, Map.of("email", u.get("email"))).andExpect(status().isAccepted());
        // unknown email gives the identical response
        post("/api/v1/auth/password-reset/request", null, Map.of("email", "ghost@example.com")).andExpect(status().isAccepted());

        var body = ArgumentCaptor.forClass(String.class);
        verify(mail).send(eq(u.get("email")), anyString(), body.capture());
        URI link = body.getValue().lines().filter(line -> line.startsWith("http")).map(URI::create).findFirst().orElseThrow();
        assertEquals("/forgot-password", link.getPath());
        assertNull(link.getQuery());
        assertTrue(link.getFragment().startsWith("token="));
        String token = link.getFragment().substring("token=".length());
        String newPw = "a-brand-new-password";
        post("/api/v1/auth/password-reset/confirm", null, Map.of("token", token, "newPassword", newPw)).andExpect(status().isNoContent());
        post("/api/v1/auth/password-reset/confirm", null, Map.of("token", token, "newPassword", newPw)).andExpect(status().isBadRequest());
        post("/api/v1/auth/login", null, Map.of("email", u.get("email"), "password", PASSWORD)).andExpect(status().isUnauthorized());
        post("/api/v1/auth/login", null, Map.of("email", u.get("email"), "password", newPw)).andExpect(status().isOk());
        post("/api/v1/auth/refresh", null, Map.of("refreshToken", u.get("refreshToken"))).andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpointsRejectMissingAndTamperedTokens() throws Exception {
        get("/api/v1/me", null).andExpect(status().isUnauthorized());
        get("/api/v1/me", "garbage.token.value").andExpect(status().isUnauthorized());
        var u = newUser();
        String t = u.get("accessToken");
        get("/api/v1/me", t.substring(0, t.length() - 3) + "abc").andExpect(status().isUnauthorized());
        get("/api/v1/orgs", null).andExpect(status().isUnauthorized());
    }
}
