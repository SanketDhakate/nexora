package com.infralio.platform.identity;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** RFC 6238 TOTP (SHA-1, 30 s step, 6 digits) and RFC 4648 base32 (no padding). */
public final class Totp {
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private Totp() {}

    public static byte[] newSecret() { byte[] b = new byte[20]; new SecureRandom().nextBytes(b); return b; }

    public static String base32(byte[] in) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte b : in) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) { sb.append(ALPHABET.charAt((buffer >> (bits - 5)) & 31)); bits -= 5; }
        }
        if (bits > 0) sb.append(ALPHABET.charAt((buffer << (5 - bits)) & 31));
        return sb.toString();
    }

    public static String code(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int off = h[h.length - 1] & 0xf;
            int bin = ((h[off] & 0x7f) << 24) | ((h[off + 1] & 0xff) << 16) | ((h[off + 2] & 0xff) << 8) | (h[off + 3] & 0xff);
            return String.format("%06d", bin % 1_000_000);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    /** Returns the matching time step (within ±1 step of now) or -1. The caller must reject steps <= the last accepted one (replay). */
    public static long verify(byte[] secret, String candidate, long nowMillis) {
        if (candidate == null || !candidate.matches("\\d{6}")) return -1;
        long cur = nowMillis / 30_000;
        for (long s = cur - 1; s <= cur + 1; s++)
            if (java.security.MessageDigest.isEqual(code(secret, s).getBytes(), candidate.getBytes())) return s;
        return -1;
    }
}
