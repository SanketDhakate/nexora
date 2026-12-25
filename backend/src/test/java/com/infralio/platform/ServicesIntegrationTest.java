package com.infralio.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Console-side modules: workflows, deployments, billing, MFA, monitors/alerts, and cross-tenant isolation on every new surface. */
class ServicesIntegrationTest extends AbstractIntegrationTest {

    @Test
    void workflowWebhookTriggerQueuesAnExecutionAndTokenIsChecked() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), project = newProject(t, org);
        String base = "/api/v1/orgs/" + org + "/projects/" + project + "/workflows";
        var created = body(post(base, t, Map.of("name", "hook", "triggerType", "WEBHOOK", "definition", Map.of("steps", List.of(Map.of("type", "log", "message", "got {{trigger.body.x}}")))))
                .andExpect(status().isCreated()));
        String id = created.get("id").asText(), path = created.get("webhookPath").asText();
        assertTrue(path.startsWith("/public/hooks/workflows/" + id + "/whk_"));
        mvc.perform(MockMvcRequestBuilders.post(path).contentType("application/json").content("{\"x\":1}")).andExpect(status().isAccepted());
        mvc.perform(MockMvcRequestBuilders.post("/public/hooks/workflows/" + id + "/whk_wrong").contentType("application/json").content("{}")).andExpect(status().isNotFound());
        get(base + "/" + id + "/executions", t).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        // invalid definitions are rejected up front
        post(base, t, Map.of("name", "bad", "triggerType", "MANUAL", "definition", Map.of("steps", List.of(Map.of("type", "shell"))))).andExpect(status().isBadRequest());
        post(base, t, Map.of("name", "bad cron", "triggerType", "SCHEDULE", "cron", "* * * * * *", "definition", Map.of("steps", List.of()))).andExpect(status().isBadRequest());
    }

    @Test
    void deploymentLifecycleViaCallbackAndRollback() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), project = newProject(t, org);
        String base = "/api/v1/orgs/" + org + "/projects/" + project + "/deployments";
        var d = body(post(base, t, Map.of("version", "1.0.0")).andExpect(status().isCreated()));
        String id = d.get("id").asText(), cb = d.get("callbackUrl").asText();
        String path = cb.substring(cb.indexOf("/public"));
        assertEquals("RUNNING", d.get("status").asText());
        post(path.replaceAll("/callback/.*", "/callback/dpl_wrong"), null, Map.of("status", "SUCCEEDED")).andExpect(status().isNotFound());
        post(path, null, Map.of("status", "SUCCEEDED", "log", "done")).andExpect(status().isOk());
        post(path, null, Map.of("status", "FAILED")).andExpect(status().isConflict());   // terminal states are final
        get(base + "/" + id, t).andExpect(jsonPath("$.status").value("SUCCEEDED")).andExpect(jsonPath("$.log").value(Matchers.containsString("done")));
        post(base + "/" + id + "/rollback", t, Map.of()).andExpect(status().isCreated()).andExpect(jsonPath("$.rollbackOf").value(id));
    }

    @Test
    void domainsRequireVerificationAndHostnamesAreValidated() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), project = newProject(t, org);
        String base = "/api/v1/orgs/" + org + "/projects/" + project + "/domains";
        post(base, t, Map.of("hostname", "not a host")).andExpect(status().isBadRequest());
        var d = body(post(base, t, Map.of("hostname", "App.Example-Test.com")).andExpect(status().isCreated()));
        assertEquals("app.example-test.com", d.get("hostname").asText());
        assertFalse(d.get("verified").asBoolean());
        post(base, t, Map.of("hostname", "app.example-test.com")).andExpect(status().isConflict());
    }

    @Test
    void billingFreePlanOverviewAndPaidUpgradeIsHonestlyUnavailable() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t);
        get("/api/v1/orgs/" + org + "/billing", t).andExpect(status().isOk()).andExpect(jsonPath("$.plan").value("FREE")).andExpect(jsonPath("$.paymentsConfigured").value(false));
        putJson("/api/v1/orgs/" + org + "/billing/plan", t, Map.of("plan", "PRO")).andExpect(status().isNotImplemented());
        putJson("/api/v1/orgs/" + org + "/billing/plan", t, Map.of("plan", "ENTERPRISE")).andExpect(status().isUnprocessableEntity());
        putJson("/api/v1/orgs/" + org + "/billing/plan", t, Map.of("plan", "BOGUS")).andExpect(status().isBadRequest());
    }

    @Test
    void mfaEnrolmentRequiresValidCodeAndGatesLogin() throws Exception {
        var u = newUser();
        String t = u.get("accessToken");
        var setup = body(post("/api/v1/account/mfa/setup", t, Map.of()).andExpect(status().isOk()));
        String otpauthUri = setup.get("otpauthUri").asText();
        assertTrue(otpauthUri.startsWith("otpauth://totp/Infralio:"));
        assertTrue(otpauthUri.contains("&issuer=Infralio&"));
        post("/api/v1/account/mfa/enable", t, Map.of("code", "000000")).andExpect(status().isBadRequest());
        // compute a valid code from the returned base32 secret
        byte[] secret = base32Decode(setup.get("secret").asText());
        String code = com.infralio.platform.identity.Totp.code(secret, System.currentTimeMillis() / 30_000);
        var enabled = body(post("/api/v1/account/mfa/enable", t, Map.of("code", code)).andExpect(status().isOk()));
        assertEquals(8, enabled.get("recoveryCodes").size());
        // password alone no longer suffices
        post("/api/v1/auth/login", null, Map.of("email", u.get("email"), "password", PASSWORD)).andExpect(status().isUnauthorized());
        // a recovery code works exactly once
        String recovery = enabled.get("recoveryCodes").get(0).asText();
        post("/api/v1/auth/login", null, Map.of("email", u.get("email"), "password", PASSWORD, "totpCode", recovery)).andExpect(status().isOk());
        post("/api/v1/auth/login", null, Map.of("email", u.get("email"), "password", PASSWORD, "totpCode", recovery)).andExpect(status().isUnauthorized());
    }

    @Test
    void monitorsRejectInternalTargetsAndAlertsAreCreatable() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t), project = newProject(t, org);
        String base = "/api/v1/orgs/" + org + "/projects/" + project;
        post(base + "/monitors", t, Map.of("name", "meta", "url", "http://169.254.169.254/latest/meta-data")).andExpect(status().isBadRequest());
        post(base + "/monitors", t, Map.of("name", "local", "url", "http://localhost:8080/x")).andExpect(status().isBadRequest());
        post(base + "/alerts", t, Map.of("name", "errs", "metric", "ERROR_RATE", "threshold", 5.0, "windowMinutes", 5)).andExpect(status().isCreated());
        post(base + "/alerts", t, Map.of("name", "bad", "metric", "NOPE", "threshold", 1.0)).andExpect(status().isBadRequest());
    }

    @Test
    void everyNewConsoleSurfaceIs404ForOutsiders() throws Exception {
        String at = newUser().get("accessToken"), mt = newUser().get("accessToken");
        String org = newOrg(at), project = newProject(at, org);
        String p = "/api/v1/orgs/" + org + "/projects/" + project;
        for (String path : List.of(p + "/workflows", p + "/deployments", p + "/domains", p + "/environments", p + "/monitors", p + "/alerts", p + "/alert-events", p + "/secrets",
                p + "/auth-users", p + "/observability/metrics", p + "/observability/logs", p + "/observability/errors", p + "/ai/providers", p + "/ai/usage", p + "/ai/recommendations",
                p + "/databases", p + "/router/rules", "/api/v1/orgs/" + org + "/billing", "/api/v1/orgs/" + org + "/billing/invoices", "/api/v1/orgs/" + org + "/integrations",
                "/api/v1/orgs/" + org + "/resources", "/api/v1/orgs/" + org + "/cost"))
            get(path, mt).andExpect(status().isNotFound());
        // owner sees them
        get(p + "/workflows", at).andExpect(status().isOk());
        get(p + "/observability/metrics", at).andExpect(status().isOk());
    }

    private static byte[] base32Decode(String s) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (char c : s.toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(c);
            bits += 5;
            if (bits >= 8) { out.write((buffer >> (bits - 8)) & 0xff); bits -= 8; }
        }
        return out.toByteArray();
    }
}
