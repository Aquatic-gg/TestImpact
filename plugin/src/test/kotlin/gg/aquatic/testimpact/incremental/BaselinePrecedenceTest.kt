package gg.aquatic.testimpact.incremental

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BaselinePrecedenceTest {
    @Test
    fun `a checkout with a marker and a usable snapshot never reads the store`() {
        assertFalse(BaselinePrecedence.consults(hasMarker = true, localUsable = true))
        assertTrue(BaselinePrecedence.consults(hasMarker = true, localUsable = false))
        assertTrue(BaselinePrecedence.consults(hasMarker = false, localUsable = true))
        assertTrue(BaselinePrecedence.consults(hasMarker = false, localUsable = false))
    }

    @Test
    fun `an accepted baseline supplies only what the checkout lacks`() {
        for (marker in listOf(true, false)) {
            for (usable in listOf(true, false)) {
                assertTrue(BaselinePrecedence.suppliesMarker(marker) == !marker, "marker=$marker")
                assertTrue(BaselinePrecedence.suppliesSnapshot(usable) == !usable, "usable=$usable")
            }
        }
    }

    @Test
    fun `a usable local snapshot keeps its place whatever the baseline holds`() {
        assertFalse(BaselinePrecedence.suppliesSnapshot(localUsable = true))
        assertTrue(BaselinePrecedence.suppliesSnapshot(localUsable = false))
    }

    @Test
    fun `a local marker keeps its place whatever the baseline holds`() {
        assertFalse(BaselinePrecedence.suppliesMarker(hasMarker = true))
        assertTrue(BaselinePrecedence.suppliesMarker(hasMarker = false))
    }
}
