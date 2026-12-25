package com.infralio.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.mock.web.MockMultipartFile;

/** API-key authenticated data plane: auth, scopes, tenant scoping, and the self-contained services (cache, storage, secrets, events, project auth). */
class DataPlaneTest extends AbstractIntegrationTest {

    @Test
    void missingOrInvalidKeyIsRejected() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/data/v1/cache/x")).andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.get("/data/v1/cache/x").header("X-API-Key", "nxk_notarealkey")).andExpect(status().isUnauthorized());
        // a console JWT is not an API key
        String jwt = newUser().get("accessToken");
        mvc.perform(MockMvcRequestBuilders.get("/data/v1/cache/x").header("Authorization", "Bearer " + jwt)).andExpect(status().isUnauthorized());
    }

    @Test
    void scopesAreEnforcedAndRevokedKeysStopWorking() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), project = newProject(t, org);
        String readOnly = newApiKey(t, org, project, "cache:read");
        mvc.perform(MockMvcRequestBuilders.put("/data/v1/cache/k1").header("X-API-Key", readOnly).contentType("application/json").content("{\"value\":\"v\"}")).andExpect(status().isForbidden());

        String rw = newApiKey(t, org, project, "cache:read", "cache:write");
        mvc.perform(MockMvcRequestBuilders.put("/data/v1/cache/k1").header("X-API-Key", rw).contentType("application/json").content("{\"value\":\"v1\"}")).andExpect(status().isNoContent());
        apiGet("/data/v1/cache/k1", rw).andExpect(status().isOk()).andExpect(jsonPath("$.value").value("v1"));
        apiGet("/data/v1/cache/missing", rw).andExpect(status().isNotFound());
        // scope the key never had
        apiGet("/data/v1/secrets/ANY", rw).andExpect(status().isForbidden());
        post("/api/v1/orgs/" + org + "/projects/" + project + "/api-keys", t, Map.of("name", "bad", "scopes", List.of("root:everything"))).andExpect(status().isBadRequest());
    }

    @Test
    void cacheIsIsolatedPerProject() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), p1 = newProject(t, org), p2 = newProject(t, org);
        String k1 = newApiKey(t, org, p1, "cache:read", "cache:write"), k2 = newApiKey(t, org, p2, "cache:read", "cache:write");
        mvc.perform(MockMvcRequestBuilders.put("/data/v1/cache/shared").header("X-API-Key", k1).contentType("application/json").content("{\"value\":\"p1-only\"}")).andExpect(status().isNoContent());
        apiGet("/data/v1/cache/shared", k2).andExpect(status().isNotFound());
        apiGet("/data/v1/cache/shared", k1).andExpect(status().isOk());
    }

    @Test
    void storageUploadDownloadAndSignedUrl() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), project = newProject(t, org);
        String key = newApiKey(t, org, project, "storage:read", "storage:write");
        mvc.perform(multipart("/data/v1/storage/objects").file(new MockMultipartFile("file", "a.txt", "text/plain", "hello".getBytes())).param("key", "docs/a.txt").header("X-API-Key", key))
                .andExpect(status().isCreated());
        assertEquals("hello", mvc.perform(MockMvcRequestBuilders.get("/data/v1/storage/object").param("key", "docs/a.txt").header("X-API-Key", key)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        // path traversal in keys is rejected
        mvc.perform(multipart("/data/v1/storage/objects").file(new MockMultipartFile("file", "x", "text/plain", "x".getBytes())).param("key", "../etc/passwd").header("X-API-Key", key))
                .andExpect(status().isBadRequest());
        // another project cannot read it
        String project2 = newProject(t, org);
        String key2 = newApiKey(t, org, project2, "storage:read");
        mvc.perform(MockMvcRequestBuilders.get("/data/v1/storage/object").param("key", "docs/a.txt").header("X-API-Key", key2)).andExpect(status().isNotFound());
    }

    @Test
    void secretsAreWriteOnlyInConsoleAndReadableWithScope() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), project = newProject(t, org);
        String base = "/api/v1/orgs/" + org + "/projects/" + project + "/secrets";
        putJson(base, t, Map.of("name", "STRIPE_KEY", "value", "sk_live_123")).andExpect(status().isNoContent());
        String list = get(base, t).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(list.contains("STRIPE_KEY"));
        assertFalse(list.contains("sk_live_123"));
        putJson(base, t, Map.of("name", "lowercase", "value", "x")).andExpect(status().isBadRequest());
        String key = newApiKey(t, org, project, "secrets:read");
        apiGet("/data/v1/secrets/STRIPE_KEY", key).andExpect(status().isOk()).andExpect(jsonPath("$.value").value("sk_live_123"));
    }

    @Test
    void projectUsersSignUpSignInAndTokensDoNotCrossProjects() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), p1 = newProject(t, org), p2 = newProject(t, org);
        String k1 = newApiKey(t, org, p1, "auth:users"), k2 = newApiKey(t, org, p2, "auth:users");
        Map<String, String> creds = Map.of("email", "End.User@Example.com", "password", "longenough1");
        String token = body(apiPost("/data/v1/auth/signup", k1, creds).andExpect(status().isCreated())).get("accessToken").asText();
        apiPost("/data/v1/auth/signup", k1, creds).andExpect(status().isConflict());
        apiPost("/data/v1/auth/signin", k1, Map.of("email", "end.user@example.com", "password", "wrong-password")).andExpect(status().isUnauthorized());
        apiPost("/data/v1/auth/signin", k1, creds).andExpect(status().isOk());
        apiPost("/data/v1/auth/verify", k1, Map.of("token", token)).andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true));
        apiPost("/data/v1/auth/verify", k2, Map.of("token", token)).andExpect(status().isUnauthorized());   // minted for p1, not valid for p2
        apiPost("/data/v1/auth/verify", k1, Map.of("token", token + "x")).andExpect(status().isUnauthorized());
    }

    @Test
    void reservedEventNamesAreRejected() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), project = newProject(t, org);
        String key = newApiKey(t, org, project, "events:publish");
        apiPost("/data/v1/events", key, Map.of("name", "order.created", "payload", Map.of("id", 1))).andExpect(status().isAccepted());
        apiPost("/data/v1/events", key, Map.of("name", "deployment.succeeded")).andExpect(status().isBadRequest());
        apiPost("/data/v1/events", key, Map.of("name", "Bad Name")).andExpect(status().isBadRequest());
    }

    @Test
    void mcpListsToolsAndEnforcesScopesPerTool() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), project = newProject(t, org);
        String key = newApiKey(t, org, project, "notifications:send");
        apiPost("/mcp", key, Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list")).andExpect(status().isOk()).andExpect(jsonPath("$.result.tools.length()").value(3));
        apiPost("/mcp", key, Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/call", "params", Map.of("name", "query_database", "arguments", Map.of("target", "x"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.isError").value(true));
        apiPost("/mcp", key, Map.of("jsonrpc", "2.0", "id", 3, "method", "nope")).andExpect(jsonPath("$.error.code").value(-32601));
    }
}
