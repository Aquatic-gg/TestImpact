package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DoomedByNameTest {
    @Test
    fun loadsTheClassOnlyThroughItsName() {
        val type = Class.forName("named.Doomed")
        assertEquals("named.Doomed", type.getDeclaredConstructor().newInstance().javaClass.name)
    }
}
