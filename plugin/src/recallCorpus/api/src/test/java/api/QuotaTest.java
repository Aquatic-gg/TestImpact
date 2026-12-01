package api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class QuotaTest {
    @Test
    void readsTheCopiedFile() {
        assertEquals(
            8, Quota.max());
    }
}
