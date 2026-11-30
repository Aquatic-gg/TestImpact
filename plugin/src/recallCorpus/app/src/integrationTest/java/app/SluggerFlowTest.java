package app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SluggerFlowTest {
    @Test
    void slugsInTheCustomSuite() {
        assertEquals(
            "ab", new Slugger().slug(" Ab "));
    }
}
