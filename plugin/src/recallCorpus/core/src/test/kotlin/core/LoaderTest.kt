package core

import core.reflect.Loader
import core.reflect.Named
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LoaderTest {
    @Test
    fun loadsASiblingByName() {
        val named = Loader().load("Plugin") as Named
        assertEquals(
            "plugin", named.name())
    }
}
