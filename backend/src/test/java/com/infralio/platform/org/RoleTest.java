package com.infralio.platform.org;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class RoleTest {
    @Test
    void ordersByPrivilege() {
        assertTrue(Role.OWNER.atLeast(Role.ADMIN));
        assertTrue(Role.DEVELOPER.atLeast(Role.VIEWER));
        assertFalse(Role.VIEWER.atLeast(Role.DEVELOPER));
        assertFalse(Role.ADMIN.atLeast(Role.OWNER));
    }
}
