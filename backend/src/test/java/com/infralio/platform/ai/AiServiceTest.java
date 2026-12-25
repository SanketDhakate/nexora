package com.infralio.platform.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class AiServiceTest {
    @Test
    void cosineBasics() {
        assertEquals(1.0, AiService.cosine(new float[]{1, 2, 3}, new float[]{2, 4, 6}), 1e-9);
        assertEquals(0.0, AiService.cosine(new float[]{1, 0}, new float[]{0, 1}), 1e-9);
        assertEquals(-1.0, AiService.cosine(new float[]{1, 0}, new float[]{-1, 0}), 1e-9);
        assertEquals(0.0, AiService.cosine(new float[]{0, 0}, new float[]{1, 1}), 1e-9);
        assertEquals(-1.0, AiService.cosine(new float[]{1}, new float[]{1, 2}), 1e-9);   // dimension mismatch never ranks first
    }

    @Test
    void packUnpackRoundTrips() {
        float[] v = {0.5f, -1.25f, 3.0e-5f, 42f};
        assertArrayEquals(v, AiService.unpack(AiService.pack(v)));
    }

    @Test
    void chunkingCoversTextWithOverlapAndNoEmptyChunks() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 400; i++) sb.append("Sentence number ").append(i).append(" is here. ");
        List<String> chunks = AiService.chunk(sb.toString());
        assertTrue(chunks.size() > 5);
        chunks.forEach(c -> { assertFalse(c.isBlank()); assertTrue(c.length() <= 800); });
        assertTrue(chunks.get(0).startsWith("Sentence number 0"));
        assertTrue(chunks.get(chunks.size() - 1).endsWith("Sentence number 399 is here."));
        assertEquals(List.of("short"), AiService.chunk("  short  "));
        assertTrue(AiService.chunk("   ").isEmpty());
    }
}
