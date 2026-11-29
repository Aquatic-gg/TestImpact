package app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import api.FakeGreeter;
import org.junit.jupiter.api.Test;

class WelcomeTest {
    private final Welcome welcome = new Welcome(new FakeGreeter());

    @Test
    void greetsANamedGuest() {
        assertEquals(
            "hi bo?", welcome.welcome("bo"));
    }

    @Test
    void notesAnEmptyName() {
        assertEquals(
            "nobody", welcome.welcome(""));
    }
}
