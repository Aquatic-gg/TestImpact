package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HandlersTest {
    @Test
    fun findsTheClassNamedInAResource() {
        assertEquals(
            "resource", Handlers().labelOf())
    }
}
