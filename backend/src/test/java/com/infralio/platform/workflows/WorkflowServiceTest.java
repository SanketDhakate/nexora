package com.infralio.platform.workflows;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infralio.platform.common.ApiException;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

class WorkflowServiceTest {
    private final ObjectMapper m = new ObjectMapper();

    private void ok(String json) throws Exception { WorkflowService.validateDefinition(m.readTree(json)); }
    private void bad(String json) throws Exception { assertThrows(ApiException.class, () -> WorkflowService.validateDefinition(m.readTree(json))); }

    @Test
    void acceptsValidDefinitionAndRejectsMalformed() throws Exception {
        ok("{\"steps\":[{\"type\":\"log\",\"message\":\"x\"},{\"type\":\"delay\",\"seconds\":5},{\"type\":\"http\",\"url\":\"https://e.com\",\"method\":\"post\"},"
                + "{\"type\":\"notify\",\"channel\":\"EMAIL\",\"to\":\"a@b.c\"},{\"type\":\"db\",\"operation\":\"SELECT\"},{\"type\":\"event\",\"name\":\"a.b\"}]}");
        bad("{}");
        bad("{\"steps\":[{\"type\":\"shell\"}]}");
        bad("{\"steps\":[{\"type\":\"delay\",\"seconds\":61}]}");
        bad("{\"steps\":[{\"type\":\"http\"}]}");
        bad("{\"steps\":[{\"type\":\"http\",\"url\":\"https://e.com\",\"method\":\"TRACE\"}]}");
        bad("{\"steps\":[{\"type\":\"event\",\"name\":\"Bad Name!\"}]}");
        StringBuilder many = new StringBuilder("{\"steps\":[");
        for (int i = 0; i < 51; i++) many.append(i > 0 ? "," : "").append("{\"type\":\"log\",\"message\":\"x\"}");
        bad(many.append("]}").toString());
    }

    @Test
    void cronValidationAndMinimumInterval() {
        ZonedDateTime base = ZonedDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        assertEquals(base.plusMinutes(5), WorkflowService.nextRun("0 */5 * * * *", base));
        assertEquals(base.plusHours(1), WorkflowService.nextRun("0 0 * * * *", base));
        assertThrows(ApiException.class, () -> WorkflowService.nextRun("*/10 * * * * *", base));   // every 10 s
        assertThrows(ApiException.class, () -> WorkflowService.nextRun("not a cron", base));
        assertThrows(ApiException.class, () -> WorkflowService.nextRun(null, base));
    }
}
