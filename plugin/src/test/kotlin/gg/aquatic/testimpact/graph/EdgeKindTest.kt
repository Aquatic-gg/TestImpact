package gg.aquatic.testimpact.graph

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EdgeKindTest {

    @Test
    fun `only a folded constant and an erased typealias run no code of their target`() {
        val silent = EdgeKind.entries.filter { !it.runsCode }.toSet()

        assertEquals(setOf(EdgeKind.CONSTANT, EdgeKind.TYPEALIAS), silent)
    }

    @Test
    fun `every other kind keeps the taint of the result cache`() {
        val tainting = EdgeKind.entries - setOf(EdgeKind.CONSTANT, EdgeKind.TYPEALIAS)

        assertTrue(tainting.isNotEmpty())
        assertTrue(tainting.all { it.runsCode }, "$tainting")
    }
}
