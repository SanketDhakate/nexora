package com.infralio.platform.identity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infralio.platform.common.*;
import com.infralio.platform.identity.AuthDtos.AuthResponse;
import jakarta.servlet.http.*;
import jakarta.validation.constraints.NotBlank;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/**
 * Authorization-code sign-in for GitHub, Google and any OIDC provider (Keycloak). The state parameter is HMAC-signed and bound
 * to an HttpOnly cookie (login-CSRF protection). Only provider-verified emails are accepted. Tokens never travel in the redirect:
 * the console receives a 60 s single-use code and exchanges it via POST.
 */
@RestController
@RequestMapping("/api/v1/auth/oauth")
public class OAuthController {
    public record ExchangeRequest(@NotBlank String code) {}
    private final InfralioProperties props;
    private final JdbcTemplate jdbc;
    private final AuthService auth;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public OAuthController(InfralioProperties props, JdbcTemplate jdbc, AuthService auth, ObjectMapper mapper) { this.props = props; this.jdbc = jdbc; this.auth = auth; this.mapper = mapper; }

    private InfralioProperties.OAuth.Provider provider(String name) {
        var p = props.oauth() == null || props.oauth().providers() == null ? null : props.oauth().providers().get(name);
        if (p == null || !p.configured() || p.authorizeUrl() == null || p.authorizeUrl().startsWith("/")) throw ApiException.notFound("OAuth provider");
        return p;
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(("oauth-state:" + props.jwt().secret()).getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private String redirectUri(String name) { return props.publicUrl() + "/api/v1/auth/oauth/" + name + "/callback"; }
    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    @GetMapping("/providers")
    public List<String> providers() {
        List<String> out = new ArrayList<>();
        if (props.oauth() != null && props.oauth().providers() != null)
            props.oauth().providers().forEach((k, v) -> { if (v.configured() && v.authorizeUrl() != null && !v.authorizeUrl().startsWith("/")) out.add(k); });
        Collections.sort(out);
        return out;
    }

    @GetMapping("/{name}/start")
    public void start(@PathVariable String name, HttpServletResponse res) throws Exception {
        var p = provider(name);
        String nonce = Tokens.random(18);
        long exp = Instant.now().plusSeconds(600).getEpochSecond();
        String state = nonce + "." + exp + "." + sign(name + "|" + nonce + "|" + exp);
        Cookie c = new Cookie("nx_oauth", nonce);
        c.setHttpOnly(true);
        c.setSecure(props.publicUrl() != null && props.publicUrl().startsWith("https://"));
        c.setPath("/api/v1/auth/oauth");
        c.setMaxAge(600);
        res.addCookie(c);
        res.sendRedirect(p.authorizeUrl() + "?response_type=code&client_id=" + enc(p.clientId()) + "&redirect_uri=" + enc(redirectUri(name))
                + "&scope=" + enc(p.scope() == null ? "" : p.scope()) + "&state=" + enc(state));
    }

    @GetMapping("/{name}/callback")
    public void callback(@PathVariable String name, @RequestParam(required = false) String code, @RequestParam(required = false) String state,
                         HttpServletRequest req, HttpServletResponse res) throws Exception {
        String back = props.consoleUrl() + "/auth/callback";
        try {
            var p = provider(name);
            if (code == null || state == null) throw ApiException.badRequest("OAUTH_FAILED", "missing code");
            String[] parts = state.split("\\.");
            String cookie = req.getCookies() == null ? null : Arrays.stream(req.getCookies()).filter(c -> c.getName().equals("nx_oauth")).map(Cookie::getValue).findFirst().orElse(null);
            if (parts.length != 3 || cookie == null || !cookie.equals(parts[0]) || Long.parseLong(parts[1]) < Instant.now().getEpochSecond()
                    || !MessageDigestEq(sign(name + "|" + parts[0] + "|" + parts[1]), parts[2])) throw ApiException.badRequest("OAUTH_FAILED", "bad state");
            String accessToken = exchangeCode(p, name, code);
            UUID userId = resolveUser(name, p, accessToken);
            String one = Tokens.random(32);
            jdbc.update("INSERT INTO oauth_login_codes (user_id, code_hash, expires_at) VALUES (?, ?, ?)", userId, Tokens.sha256Hex(one), java.sql.Timestamp.from(Instant.now().plusSeconds(60)));
            res.sendRedirect(back + "?code=" + enc(one));
        } catch (Exception e) {
            res.sendRedirect(back + "?error=" + enc(e instanceof ApiException ? "oauth_failed" : "oauth_error"));
        }
    }

    private static boolean MessageDigestEq(String a, String b) { return java.security.MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8)); }

    private String exchangeCode(InfralioProperties.OAuth.Provider p, String name, String code) throws Exception {
        String form = "grant_type=authorization_code&code=" + enc(code) + "&redirect_uri=" + enc(redirectUri(name)) + "&client_id=" + enc(p.clientId()) + "&client_secret=" + enc(p.clientSecret());
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(p.tokenUrl())).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json").POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        String t = r.statusCode() == 200 ? mapper.readTree(r.body()).path("access_token").asText("") : "";
        if (t.isEmpty()) throw ApiException.badRequest("OAUTH_FAILED", "token exchange failed");
        return t;
    }

    private JsonNode get(String url, String token) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + token)
                .header("Accept", "application/json").header("User-Agent", "infralio").GET().build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) throw ApiException.badRequest("OAUTH_FAILED", "userinfo failed");
        return mapper.readTree(r.body());
    }

    private UUID resolveUser(String name, InfralioProperties.OAuth.Provider p, String token) throws Exception {
        JsonNode info = get(p.userInfoUrl(), token);
        String sub = info.hasNonNull("sub") ? info.get("sub").asText() : info.path("id").asText("");
        String email = info.path("email").asText("");
        boolean verified = info.path("email_verified").asBoolean(false);
        if (name.equals("github")) {   // /user may hide the email; the emails API says which are verified
            email = ""; verified = false;
            for (JsonNode e : get("https://api.github.com/user/emails", token))
                if (e.path("primary").asBoolean() && e.path("verified").asBoolean()) { email = e.path("email").asText(""); verified = true; }
        }
        if (sub.isEmpty() || email.isEmpty() || !verified) throw ApiException.badRequest("OAUTH_FAILED", "no verified email");
        email = email.trim().toLowerCase(Locale.ROOT);
        List<UUID> linked = jdbc.queryForList("SELECT user_id FROM oauth_identities WHERE provider = ? AND provider_user_id = ?", UUID.class, name, sub);
        if (!linked.isEmpty()) return linked.get(0);
        List<UUID> existing = jdbc.queryForList("SELECT id FROM users WHERE email = ? AND status = 'ACTIVE'", UUID.class, email);
        UUID uid;
        if (existing.isEmpty()) {
            uid = UUID.randomUUID();
            String display = info.path("name").asText(email.substring(0, email.indexOf('@')));
            jdbc.update("INSERT INTO users (id, email, password_hash, display_name, email_verified) VALUES (?, ?, NULL, ?, TRUE)", uid, email, display.substring(0, Math.min(120, display.length())));
        } else uid = existing.get(0);
        jdbc.update("INSERT INTO oauth_identities (user_id, provider, provider_user_id) VALUES (?, ?, ?)", uid, name, sub);
        return uid;
    }

    @PostMapping("/exchange")
    public AuthResponse exchange(@RequestBody ExchangeRequest r, HttpServletRequest http) {
        UUID uid = jdbc.query("UPDATE oauth_login_codes SET used_at = now() WHERE code_hash = ? AND used_at IS NULL AND expires_at > now() RETURNING user_id",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, Tokens.sha256Hex(r.code()));
        if (uid == null) throw ApiException.unauthorized("Invalid or expired code");
        return auth.issueFor(uid, http.getHeader("User-Agent"));
    }
}
