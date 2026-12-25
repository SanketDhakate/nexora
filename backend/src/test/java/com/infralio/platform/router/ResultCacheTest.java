package com.infralio.platform.router;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ResultCacheTest {
    @Test
    void expiresAndInvalidatesPerProjectTarget() {
        ResultCache c = new ResultCache();
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID();
        String k1 = ResultCache.prefix(p1, "orders") + "q1", k2 = ResultCache.prefix(p2, "orders") + "q1", k3 = ResultCache.prefix(p1, "users") + "q1";
        c.put(k1, "A", 10, 0); c.put(k2, "B", 10, 0); c.put(k3, "C", 10, 0);
        assertEquals("A", c.get(k1, 5_000));
        assertNull(c.get(k1, 10_001));   // expired
        c.invalidate(p1, "orders");
        assertNull(c.get(k1, 1));
        assertEquals("B", c.get(k2, 1));   // other tenant untouched
        assertEquals("C", c.get(k3, 1));   // other target untouched
    }
}
