package app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DispatcherTest {
    @Test
    void loadsAClassOfAnotherPackageByName() throws Exception {
        assertEquals(
            "extension", new Dispatcher().labelOf("Extension"));
    }
}
