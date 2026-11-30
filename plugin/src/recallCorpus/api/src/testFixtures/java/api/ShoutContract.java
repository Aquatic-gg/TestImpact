// recall-scenario: abstract-test-base
package api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public abstract class ShoutContract {
    private static final String MARK = "!";

    protected abstract String shout(String value);

    protected String expected(String value) {
        return value.toUpperCase() + MARK;
    }

    @Test
    public void shoutsLoud() {
        assertEquals(
            expected("ab"), shout("ab"));
    }
}
