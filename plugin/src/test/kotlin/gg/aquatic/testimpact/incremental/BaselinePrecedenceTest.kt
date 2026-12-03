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
                assertTrue(BaselinePrecedence.suppliesMarker(marker, accepted = true) == !marker, "marker=$marker")
                assertTrue(BaselinePrecedence.suppliesSnapshot(usable, accepted = true) == !usable, "usable=$usable")
                assertFalse(BaselinePrecedence.suppliesMarker(marker, accepted = false))
                assertFalse(BaselinePrecedence.suppliesSnapshot(usable, accepted = false))
            }
        }
    }

    @Test
    fun `a usable local snapshot keeps its place whatever the baseline holds`() {
        assertFalse(BaselinePrecedence.suppliesSnapshot(localUsable = true, accepted = true))
        assertTrue(BaselinePrecedence.suppliesSnapshot(localUsable = false, accepted = true))
    }

    @Test
    fun `a local marker keeps its place whatever the baseline holds`() {
        assertFalse(BaselinePrecedence.suppliesMarker(hasMarker = true, accepted = true))
        assertTrue(BaselinePrecedence.suppliesMarker(hasMarker = false, accepted = true))
    }
}
