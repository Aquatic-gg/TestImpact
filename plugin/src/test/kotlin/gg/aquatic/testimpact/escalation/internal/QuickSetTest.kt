package gg.aquatic.testimpact.escalation.internal

import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RunPhase
import gg.aquatic.testimpact.escalation.state.RunResult
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class QuickSetTest {
    @Test
    fun `a red class with spaces narrows to itself and its nested classes`() {
        val name = "app.Calc (1) says y"
        val state = RedState(true, setOf(name), false, RunPhase.FULL, RunResult.RED)
        val set = QuickSet(state, state.red, emptySet())
        assertEquals(listOf(name, "$name$*"), set.patterns())
    }
}
