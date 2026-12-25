package com.infralio.platform;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Cross-tenant and RBAC guarantees. A foreign org/project must be indistinguishable from a missing one (404). */
class TenantIsolationTest extends AbstractIntegrationTest {

    @Test
    void outsiderCannotSeeOrTouchAnotherTenant() throws Exception {
        var alice = newUser();
        var mallory = newUser();
        String at = alice.get("accessToken"), mt = mallory.get("accessToken");
        String org = newOrg(at);
        String project = newProject(at, org);
        String base = "/api/v1/orgs/" + org;

        get(base, mt).andExpect(status().isNotFound());
        get(base + "/projects", mt).andExpect(status().isNotFound());
        get(base + "/projects/" + project, mt).andExpect(status().isNotFound());
        get(base + "/members", mt).andExpect(status().isNotFound());
        get(base + "/audit-logs", mt).andExpect(status().isNotFound());
        get(base + "/overview", mt).andExpect(status().isNotFound());
        get(base + "/projects/" + project + "/api-keys", mt).andExpect(status().isNotFound());
        post(base + "/projects", mt, Map.of("name", "evil")).andExpect(status().isNotFound());
        post(base + "/projects/" + project + "/api-keys", mt, Map.of("name", "k", "scopes", List.of("database:read")))
                .andExpect(status().isNotFound());
        mvc.perform(delete(base + "/projects/" + project).header("Authorization", "Bearer " + mt)).andExpect(status().isNotFound());
        mvc.perform(put(base + "/projects/" + project).header("Authorization", "Bearer " + mt)
                .contentType("application/json").content("{\"name\":\"pwned\"}")).andExpect(status().isNotFound());

        // listing own orgs never leaks the other tenant
        get("/api/v1/orgs", mt).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        // owner still sees the project untouched
        String after = get(base + "/projects/" + project, at).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(after.contains("pwned"));
    }

    @Test
    void projectIdFromAnotherOrgCannotBeReachedThroughOwnOrg() throws Exception {
        var alice = newUser();
        var bob = newUser();
        String orgA = newOrg(alice.get("accessToken"));
        String projectA = newProject(alice.get("accessToken"), orgA);
        String orgB = newOrg(bob.get("accessToken"));   // bob is a legitimate owner of orgB

        get("/api/v1/orgs/" + orgB + "/projects/" + projectA, bob.get("accessToken")).andExpect(status().isNotFound());
        get("/api/v1/orgs/" + orgB + "/projects/" + projectA + "/api-keys", bob.get("accessToken")).andExpect(status().isNotFound());
        post("/api/v1/orgs/" + orgB + "/projects/" + projectA + "/api-keys", bob.get("accessToken"),
                Map.of("name", "k", "scopes", List.of("database:read"))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/orgs/" + orgB + "/projects/" + projectA).header("Authorization", "Bearer " + bob.get("accessToken")))
                .andExpect(status().isNotFound());
    }

    @Test
    void rolesAreEnforced() throws Exception {
        var owner = newUser();
        var viewer = newUser();
        var dev = newUser();
        String ot = owner.get("accessToken");
        String org = newOrg(ot);
        String project = newProject(ot, org);
        String base = "/api/v1/orgs/" + org;
        post(base + "/members", ot, Map.of("email", viewer.get("email"), "role", "VIEWER")).andExpect(status().isCreated());
        post(base + "/members", ot, Map.of("email", dev.get("email"), "role", "DEVELOPER")).andExpect(status().isCreated());
        String vt = viewer.get("accessToken"), dt = dev.get("accessToken");

        get(base + "/projects", vt).andExpect(status().isOk());
        post(base + "/projects", vt, Map.of("name", "nope")).andExpect(status().isForbidden());
        post(base + "/projects", dt, Map.of("name", "dev-made")).andExpect(status().isCreated());
        get(base + "/audit-logs", dt).andExpect(status().isForbidden());
        post(base + "/projects/" + project + "/api-keys", dt, Map.of("name", "k", "scopes", List.of("database:read")))
                .andExpect(status().isForbidden());
        post(base + "/members", dt, Map.of("email", newUser().get("email"), "role", "VIEWER")).andExpect(status().isForbidden());
        mvc.perform(delete(base + "/projects/" + project).header("Authorization", "Bearer " + dt)).andExpect(status().isForbidden());
        get(base + "/audit-logs", ot).andExpect(status().isOk());
    }

    @Test
    void adminCannotEscalateAndLastOwnerIsProtected() throws Exception {
        var owner = newUser();
        var admin = newUser();
        String ot = owner.get("accessToken"), at = admin.get("accessToken");
        String org = newOrg(ot);
        String base = "/api/v1/orgs/" + org;
        post(base + "/members", ot, Map.of("email", admin.get("email"), "role", "ADMIN")).andExpect(status().isCreated());

        post(base + "/members", at, Map.of("email", newUser().get("email"), "role", "OWNER")).andExpect(status().isForbidden());
        mvc.perform(patch(base + "/members/" + admin.get("userId")).header("Authorization", "Bearer " + at)
                .contentType("application/json").content("{\"role\":\"OWNER\"}")).andExpect(status().isForbidden());
        mvc.perform(delete(base + "/members/" + owner.get("userId")).header("Authorization", "Bearer " + at)).andExpect(status().isForbidden());
        // sole owner cannot leave or demote themselves
        mvc.perform(delete(base + "/members/" + owner.get("userId")).header("Authorization", "Bearer " + ot)).andExpect(status().isConflict());
        mvc.perform(patch(base + "/members/" + owner.get("userId")).header("Authorization", "Bearer " + ot)
                .contentType("application/json").content("{\"role\":\"VIEWER\"}")).andExpect(status().isConflict());
    }

    @Test
    void apiKeySecretIsShownOnceAndOnlyHashIsStored() throws Exception {
        var owner = newUser();
        String ot = owner.get("accessToken");
        String org = newOrg(ot);
        String project = newProject(ot, org);
        String path = "/api/v1/orgs/" + org + "/projects/" + project + "/api-keys";
        var created = body(post(path, ot, Map.of("name", "ci", "scopes", List.of("database:read", "storage:write"))).andExpect(status().isCreated()));
        String secret = created.get("secret").asText();
        assertTrue(secret.startsWith("nxk_"));
        String listing = get(path, ot).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(listing.contains(secret));
        post(path, ot, Map.of("name", "bad", "scopes", List.of("root:everything"))).andExpect(status().isBadRequest());
    }

    @Test
    void projectQuotaIsEnforced() throws Exception {
        var owner = newUser();
        String ot = owner.get("accessToken");
        String org = newOrg(ot);
        for (int i = 0; i < 3; i++) newProject(ot, org);   // FREE plan: 3 projects
        post("/api/v1/orgs/" + org + "/projects", ot, Map.of("name", "fourth")).andExpect(status().isPaymentRequired());
    }

    @Test
    void overviewReflectsRealData() throws Exception {
        var owner = newUser();
        String ot = owner.get("accessToken");
        String org = newOrg(ot);
        newProject(ot, org);
        get("/api/v1/orgs/" + org + "/overview", ot).andExpect(status().isOk())
                .andExpect(jsonPath("$.projects").value(1)).andExpect(jsonPath("$.members").value(1))
                .andExpect(jsonPath("$.plan").value("FREE")).andExpect(jsonPath("$.cacheHitRate").doesNotExist());
    }
}
