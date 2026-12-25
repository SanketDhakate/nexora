package com.infralio.platform.webhooks;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class WebhookSignerTest {
    @Test
    void signatureIsDeterministicAndBoundToSecretTimestampAndBody() {
        String a = WebhookSigner.sign("s3cret", 1700000000L, "{\"x\":1}");
        assertEquals(a, WebhookSigner.sign("s3cret", 1700000000L, "{\"x\":1}"));
        assertNotEquals(a, WebhookSigner.sign("other", 1700000000L, "{\"x\":1}"));
        assertNotEquals(a, WebhookSigner.sign("s3cret", 1700000001L, "{\"x\":1}"));
        assertNotEquals(a, WebhookSigner.sign("s3cret", 1700000000L, "{\"x\":2}"));
        assertEquals("t=1700000000,v1=" + a, WebhookSigner.header("s3cret", 1700000000L, "{\"x\":1}"));
        assertEquals(64, a.length());
    }
}
