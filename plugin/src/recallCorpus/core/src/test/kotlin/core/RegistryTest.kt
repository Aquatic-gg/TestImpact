package core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RegistryTest {
    @Test
    fun normalizesNames() {
        assertEquals(
            "abc", Registry.normalize("  AbC "))
    }

    @Test
    fun rejectsBlankNames() {
        assertTrue(
            Registry.isValid("a"))
        assertFalse(
            Registry.isValid("  "))
    }

    @Test
    fun picksTheFirstNonEmptyValue() {
        assertEquals(
            "x", Registry.pick("x", "y"))
        assertEquals(
            "y", Registry.pick("", "y"))
    }
}
