package com.infralio.platform.common;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class FixedWindowRateLimiterTest {
    @Test
    void blocksAfterLimitAndResetsNextWindow() {
        var l = new FixedWindowRateLimiter(3, 1000);
        assertTrue(l.tryAcquire("ip", 0));
        assertTrue(l.tryAcquire("ip", 10));
        assertTrue(l.tryAcquire("ip", 20));
        assertFalse(l.tryAcquire("ip", 30));
        assertTrue(l.tryAcquire("other", 30));
        assertTrue(l.tryAcquire("ip", 1000));
    }
}
