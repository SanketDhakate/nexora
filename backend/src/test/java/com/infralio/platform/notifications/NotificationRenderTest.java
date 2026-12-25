package com.infralio.platform.notifications;

import static org.junit.jupiter.api.Assertions.*;

import com.infralio.platform.notifications.NotificationService;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NotificationRenderTest {
    @Test
    void rendersVariablesAndLeavesUnknownEmpty() {
        assertEquals("Hi Ann, code 42 ", NotificationService.render("Hi {{name}}, code {{code}} {{missing}}", Map.of("name", "Ann", "code", "42")));
    }
}
