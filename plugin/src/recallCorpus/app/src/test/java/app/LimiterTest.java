package app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class LimiterTest {
    private final Limiter limiter = new Limiter();

    @Test
    void foldsTheApiConstants() {
        assertEquals(
            8, limiter.apiLimit());
        assertEquals(
            "recall", limiter.apiTag());
    }

    @Test
    void foldsTheCoreConstants() {
        assertEquals(
            5, limiter.coreLimit());
        assertEquals(
            "recall", limiter.coreName());
    }
}
