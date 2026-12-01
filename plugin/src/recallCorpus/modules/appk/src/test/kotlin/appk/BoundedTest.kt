package appk

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BoundedTest {
    private val bounded = Bounded()

    @Test
    fun clampsIntoTheCoreLimit() {
        assertEquals(
            0, bounded.bound(-3))
        assertEquals(
            5, bounded.bound(99))
        assertEquals(
            3, bounded.bound(3))
    }

    @Test
    fun labelsWithTheCoreName() {
        assertEquals(
            "recall-k", bounded.label())
    }

    @Test
    fun capsAtTheCompileOnlyCeiling() {
        assertEquals(7, bounded.cap(50))
        assertEquals(7, bounded.cap(8))
        assertEquals(3, bounded.cap(3))
    }

    @Test
    fun roundsWithTheCompileOnlyInline() {
        assertEquals(8, bounded.round(11))
        assertEquals(4, bounded.round(4))
        assertEquals(0, bounded.round(3))
    }

    @Test
    fun knowsSmallValues() {
        assertTrue(
            bounded.isSmall(2))
        assertFalse(
            bounded.isSmall(9))
    }
}
