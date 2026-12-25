package com.infralio.platform;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Self-hosted installs have no plan limits, which the billing overview reports as null. */
@TestPropertySource(properties = "infralio.deployment-mode=self-hosted")
class SelfHostedBillingTest extends AbstractIntegrationTest {
    @Test
    void overviewReportsUnlimitedPlan() throws Exception {
        String t = newUser().get("accessToken");
        String org = newOrg(t);
        get("/api/v1/orgs/" + org + "/billing", t).andExpect(status().isOk())
                .andExpect(jsonPath("$.deploymentMode").value("self-hosted"))
                .andExpect(jsonPath("$.limits.projects").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.usage.projects").value(0));
    }
}
