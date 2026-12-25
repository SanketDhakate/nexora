package com.infralio.platform.observability;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class AlertLogicTest {
    @Test
    void thresholdDirectionDependsOnMetric() {
        assertTrue(MonitoringService.breaches("ERROR_RATE", 5, 5.1));
        assertFalse(MonitoringService.breaches("ERROR_RATE", 5, 5.0));
        assertTrue(MonitoringService.breaches("LATENCY_P95", 500, 900));
        assertTrue(MonitoringService.breaches("UPTIME", 99.0, 98.5));   // uptime breaches when BELOW threshold
        assertFalse(MonitoringService.breaches("UPTIME", 99.0, 99.5));
    }

    @Test
    void bucketsGrowWithWindow() {
        assertEquals(300, ObservabilityService.bucketSeconds(1));
        assertEquals(3600, ObservabilityService.bucketSeconds(24));
        assertEquals(21600, ObservabilityService.bucketSeconds(24 * 30));
    }
}
