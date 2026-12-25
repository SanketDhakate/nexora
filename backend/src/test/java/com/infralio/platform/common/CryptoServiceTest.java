package com.infralio.platform.common;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class CryptoServiceTest {
    private final CryptoService crypto = new CryptoService(new byte[32]);

    @Test
    void roundTrips() {
        byte[] blob = crypto.encrypt("postgres://user:pw@host/db".getBytes(StandardCharsets.UTF_8), "conn-1".getBytes());
        assertEquals("postgres://user:pw@host/db", new String(crypto.decrypt(blob, "conn-1".getBytes()), StandardCharsets.UTF_8));
    }

    @Test
    void ciphertextIsRandomizedAndHidesPlaintext() {
        byte[] a = crypto.encrypt("secret".getBytes(), null);
        byte[] b = crypto.encrypt("secret".getBytes(), null);
        assertFalse(Arrays.equals(a, b));
        assertFalse(new String(a, StandardCharsets.ISO_8859_1).contains("secret"));
    }

    @Test
    void tamperingAndWrongContextAreRejected() {
        byte[] blob = crypto.encrypt("secret".getBytes(), "row-1".getBytes());
        assertThrows(IllegalStateException.class, () -> crypto.decrypt(blob, "row-2".getBytes()));
        blob[blob.length - 1] ^= 1;
        assertThrows(IllegalStateException.class, () -> crypto.decrypt(blob, "row-1".getBytes()));
    }

    @Test
    void rejectsWrongKeyLength() {
        assertThrows(IllegalArgumentException.class, () -> new CryptoService(new byte[16]));
    }
}
