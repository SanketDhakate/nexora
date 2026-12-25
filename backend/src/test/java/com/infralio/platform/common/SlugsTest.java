package com.infralio.platform.common;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SlugsTest {
    @Test
    void derivesValidSlugs() {
        assertEquals("acme-corp", Slugs.from("  Acme  Corp! "));
        assertEquals("cafe", Slugs.from("Café"));
        assertTrue(Slugs.isValid(Slugs.from("x".repeat(200))));
    }

    @Test
    void validatesSlugs() {
        assertTrue(Slugs.isValid("my-project-1"));
        assertFalse(Slugs.isValid("-bad"));
        assertFalse(Slugs.isValid("Bad_Slug"));
        assertFalse(Slugs.isValid(""));
        assertFalse(Slugs.isValid(null));
    }
}
