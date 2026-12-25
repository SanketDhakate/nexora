package com.infralio.platform.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class TotpTest {
    // RFC 6238 Appendix B, SHA-1, secret "12345678901234567890" (8-digit values truncated to the last 6 digits)
    private static final byte[] RFC_SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesRfc6238Vectors() {
        assertEquals("287082", Totp.code(RFC_SECRET, 59L / 30));
        assertEquals("081804", Totp.code(RFC_SECRET, 1111111109L / 30));
        assertEquals("050471", Totp.code(RFC_SECRET, 1111111111L / 30));
        assertEquals("005924", Totp.code(RFC_SECRET, 1234567890L / 30));
        assertEquals("279037", Totp.code(RFC_SECRET, 2000000000L / 30));
    }

    @Test
    void verifyAcceptsAdjacentStepsAndRejectsOthers() {
        long now = 1111111109L * 1000;
        long step = now / 30_000;
        assertEquals(step, Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step), now));
        assertEquals(step - 1, Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step - 1), now));
        assertEquals(-1, Totp.verify(RFC_SECRET, Totp.code(RFC_SECRET, step + 5), now));
        assertEquals(-1, Totp.verify(RFC_SECRET, "12345", now));
        assertEquals(-1, Totp.verify(RFC_SECRET, null, now));
        assertEquals(-1, Totp.verify(RFC_SECRET, "abcdef", now));
    }

    @Test
    void base32MatchesRfc4648Vectors() {
        assertEquals("MZXW6YTBOI", Totp.base32("foobar".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("MY", Totp.base32("f".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", Totp.base32("12345678901234567890".getBytes(StandardCharsets.US_ASCII)));
    }
}
