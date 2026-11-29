package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ByNameTest {
    @Test
    fun findsTheClassNamedInAString() {
        assertEquals(
            "target", ByName().labelOf())
    }
}
