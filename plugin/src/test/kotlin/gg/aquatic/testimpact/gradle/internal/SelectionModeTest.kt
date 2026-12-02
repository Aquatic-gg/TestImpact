package gg.aquatic.testimpact.gradle.internal

import kotlin.test.Test
import kotlin.test.assertEquals

class SelectionModeTest {

    @Test
    fun `auto selects from the git diff and from the snapshot only when incremental is on`() {
        assertEquals(setOf(SelectionMode.GIT_DIFF, SelectionMode.INCREMENTAL), SelectionMode.of(TestImpactMode.AUTO, true))
        assertEquals(setOf(SelectionMode.GIT_DIFF), SelectionMode.of(TestImpactMode.AUTO, false))
    }

    @Test
    fun `off and full never skip a test class`() {
        for (mode in listOf(TestImpactMode.OFF, TestImpactMode.FULL)) {
            assertEquals(emptySet(), SelectionMode.of(mode, true))
            assertEquals(emptySet(), SelectionMode.of(mode, false))
        }
    }
}
