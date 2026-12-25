package com.infralio.platform;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Integration base. Uses an external PostgreSQL when INFRALIO_TEST_DB_URL is set (CI service containers,
 * or a local server); otherwise starts a throwaway PostgreSQL via Testcontainers (needs Docker).
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "infralio.deployment-mode=cloud")   // subclasses can override
public abstract class AbstractIntegrationTest {
    private static PostgreSQLContainer<?> container;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        String url = System.getenv("INFRALIO_TEST_DB_URL");
        if (url != null) {
            r.add("spring.datasource.url", () -> url);
            r.add("spring.datasource.username", () -> System.getenv().getOrDefault("INFRALIO_TEST_DB_USER", "postgres"));
            r.add("spring.datasource.password", () -> System.getenv().getOrDefault("INFRALIO_TEST_DB_PASSWORD", "postgres"));
        } else {
            if (container == null) {
                container = new PostgreSQLContainer<>("postgres:16-alpine");
                container.start();
            }
            r.add("spring.datasource.url", container::getJdbcUrl);
            r.add("spring.datasource.username", container::getUsername);
            r.add("spring.datasource.password", container::getPassword);
        }
        r.add("infralio.jwt.secret", () -> "test-secret-test-secret-test-secret-1234");
        r.add("infralio.crypto.key", () -> "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        r.add("infralio.rate-limit.auth-per-minute", () -> "100000");
        r.add("infralio.storage.path", () -> System.getProperty("java.io.tmpdir") + "/infralio-test-storage");
        r.add("infralio.backup.dir", () -> System.getProperty("java.io.tmpdir") + "/infralio-test-backups");
        r.add("infralio.public-url", () -> "http://localhost:8080");
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper json;

    protected static final String PASSWORD = "correct-horse-battery";

    protected ResultActions post(String path, String token, Object body) throws Exception {
        var b = MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return mvc.perform(b);
    }

    protected ResultActions get(String path, String token) throws Exception {
        var b = MockMvcRequestBuilders.get(path);
        if (token != null) b.header("Authorization", "Bearer " + token);
        return mvc.perform(b);
    }

    protected JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    /** Registers a fresh user and returns {accessToken, refreshToken, userId, email}. */
    protected Map<String, String> newUser() throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        JsonNode n = body(post("/api/v1/auth/register", null, Map.of("email", email, "password", PASSWORD, "displayName", "Test User"))
                .andExpect(status().isCreated()));
        return Map.of("accessToken", n.get("accessToken").asText(), "refreshToken", n.get("refreshToken").asText(),
                "userId", n.get("user").get("id").asText(), "email", email);
    }

    protected ResultActions putJson(String path, String token, Object body) throws Exception {
        var b = MockMvcRequestBuilders.put(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return mvc.perform(b);
    }

    /** Creates an API key with the given scopes and returns the full secret (shown once by the API). */
    protected String newApiKey(String token, String orgId, String projectId, String... scopes) throws Exception {
        return body(post("/api/v1/orgs/" + orgId + "/projects/" + projectId + "/api-keys", token, Map.of("name", "k-" + UUID.randomUUID().toString().substring(0, 6), "scopes", java.util.List.of(scopes)))
                .andExpect(status().isCreated())).get("secret").asText();
    }

    protected ResultActions apiPost(String path, String apiKey, Object body) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(path).header("X-API-Key", apiKey).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    protected ResultActions apiGet(String path, String apiKey) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(path).header("X-API-Key", apiKey));
    }

    protected String newOrg(String token) throws Exception {
        String slug = "org-" + UUID.randomUUID().toString().substring(0, 8);
        return body(post("/api/v1/orgs", token, Map.of("name", "Org " + slug, "slug", slug)).andExpect(status().isCreated())).get("id").asText();
    }

    protected String newProject(String token, String orgId) throws Exception {
        String slug = "p-" + UUID.randomUUID().toString().substring(0, 8);
        return body(post("/api/v1/orgs/" + orgId + "/projects", token, Map.of("name", "Proj " + slug, "slug", slug))
                .andExpect(status().isCreated())).get("id").asText();
    }
}
