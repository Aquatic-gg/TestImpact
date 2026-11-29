package app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class GreeterLookupTest {
    @Test
    void usesTheRegisteredProvider() {
        assertEquals(
            "AL!", new GreeterLookup().greetAll("al"));
    }
}
