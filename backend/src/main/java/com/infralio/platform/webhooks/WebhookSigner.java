package com.infralio.platform.webhooks;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Signature scheme: header X-Infralio-Signature: t=<unix>,v1=<hex hmac-sha256 of "<t>.<body>">. Receivers should reject old timestamps. */
public final class WebhookSigner {
    private WebhookSigner() {}

    public static String sign(String secret, long timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String header(String secret, long timestamp, String body) { return "t=" + timestamp + ",v1=" + sign(secret, timestamp, body); }
}
