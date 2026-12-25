package com.infralio.platform.databases;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class EngineTest {

    @Test
    void supportsEveryDatabaseEngineValue() {
        assertArrayEquals(
                new Engine[]{Engine.POSTGRESQL, Engine.MONGODB, Engine.REDIS, Engine.PGVECTOR, Engine.OPENSEARCH},
                Engine.values());
    }

    @Test
    void resolvesKnownEngineNames() {
        assertEquals(Engine.POSTGRESQL, Engine.valueOf("POSTGRESQL"));
        assertEquals(Engine.OPENSEARCH, Engine.valueOf("OPENSEARCH"));
    }

    @Test
    void rejectsUnknownEngineNames() {
        assertThrows(IllegalArgumentException.class, () -> Engine.valueOf("MYSQL"));
    }
}
