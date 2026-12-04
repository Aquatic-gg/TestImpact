package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ConstLookupTest {
    @Test
    fun findsTheClassNamedByAConstant() {
        assertEquals("target", ConstLookup().labelOf())
    }
}
