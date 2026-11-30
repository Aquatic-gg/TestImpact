package api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AbstractCodecTest {
    private final AbstractCodec codec = new AbstractCodec() {
        @Override
        protected String hook(String value) {
            return value + value;
        }
    };

    @Test
    void wrapsTheHookResult() {
        assertEquals(
            "[abab]", codec.encode("ab"));
    }

    @Test
    void leavesEmptyInputEmpty() {
        assertEquals(
            "", codec.encode(""));
    }

    @Test
    void acceptsOnlyNonEmptyInput() {
        assertTrue(
            codec.accepts("a"));
        assertFalse(
            codec.accepts(""));
    }
}
