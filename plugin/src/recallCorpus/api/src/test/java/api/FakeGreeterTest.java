package api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FakeGreeterTest {
    @Test
    void greetsByName() {
        assertEquals(
            "hi bo", new FakeGreeter().greet("bo"));
    }
}
