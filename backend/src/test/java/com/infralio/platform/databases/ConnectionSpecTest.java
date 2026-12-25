package com.infralio.platform.databases;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConnectionSpecTest {

    @Test
    void exposesAllConnectionFieldsAndPreservesIdentity() {
        UUID id = UUID.fromString("11111111-1111-1111-1111-111111111111");

        ConnectionSpec spec = new ConnectionSpec(
                id, Engine.POSTGRESQL, "db.internal", 5432,
                "infralio", "infralio_user", "top-secret", "require");

        assertEquals(id, spec.id());
        assertEquals(Engine.POSTGRESQL, spec.engine());
        assertEquals("db.internal", spec.host());
        assertEquals(5432, spec.port());
        assertEquals("infralio", spec.database());
        assertEquals("infralio_user", spec.username());
        assertEquals("top-secret", spec.password());
        assertEquals("require", spec.sslMode());
    }

    @Test
    void stringRepresentationRedactsCredentialsAndDatabasePassword() {
        ConnectionSpec spec = new ConnectionSpec(
                UUID.fromString("22222222-2222-2222-2222-222222222222"),
                Engine.MONGODB, "mongo.internal", 27017,
                "infralio", "infralio_user", "top-secret", "verify-full");

        String rendered = spec.toString();

        assertEquals("ConnectionSpec[22222222-2222-2222-2222-222222222222 MONGODB mongo.internal:27017]", rendered);
        assertFalse(rendered.contains("infralio_user"));
        assertFalse(rendered.contains("top-secret"));
        assertFalse(rendered.contains("verify-full"));
    }

    @Test
    void recordEqualityUsesEveryConnectionField() {
        UUID id = UUID.fromString("33333333-3333-3333-3333-333333333333");
        ConnectionSpec first = new ConnectionSpec(id, Engine.REDIS, "redis.internal", 6379, "0", "default", "secret", "disable");
        ConnectionSpec same = new ConnectionSpec(id, Engine.REDIS, "redis.internal", 6379, "0", "default", "secret", "disable");
        ConnectionSpec different = new ConnectionSpec(id, Engine.REDIS, "redis.internal", 6380, "0", "default", "secret", "disable");

        assertEquals(first, same);
        assertNotEquals(first, different);
    }
}
