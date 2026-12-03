package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RunPhase
import gg.aquatic.testimpact.escalation.state.RunResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RedMemoryTest {

    @Test
    fun `no file is none and never a verdict`() {
        val memory = RedMemory.of(RedState.NONE)

        assertEquals(RedMemory.MemoryState.NONE, memory.state)
        assertFalse(memory.verdict)
        assertFalse(memory.fullRunRequired)
        assertTrue(memory.red.isEmpty())
    }

    @Test
    fun `a damaged file is damaged, owes a full run and is no verdict`() {
        val memory = RedMemory.of(RedState.CORRUPT)

        assertEquals(RedMemory.MemoryState.DAMAGED, memory.state)
        assertTrue(memory.fullRunRequired)
        assertTrue(memory.unknownFailure)
        assertFalse(memory.verdict)
    }

    @Test
    fun `a known state is copied with sorted red classes`() {
        val state = RedState(true, linkedSetOf("b.BTest", "a.ATest"), true, RunPhase.QUICK, RunResult.RED)

        val memory = RedMemory.of(state)

        assertEquals(RedMemory.MemoryState.KNOWN, memory.state)
        assertEquals(listOf("a.ATest", "b.BTest"), memory.red)
        assertEquals("quick", memory.lastPhase)
        assertEquals("red", memory.lastResult)
        assertTrue(memory.fullRunRequired)
        assertTrue(memory.unknownFailure)
        assertFalse(memory.verdict)
    }

    @Test
    fun `the not-run count of a stopped quick run is copied and absent otherwise`() {
        val stopped = RedState(true, setOf("a.A"), false, RunPhase.QUICK, RunResult.RED, quickNotRun = 2)
        val plain = RedState(true, setOf("a.A"), false, RunPhase.QUICK, RunResult.RED)

        assertEquals(2, RedMemory.of(stopped).quickNotRun)
        assertEquals(null, RedMemory.of(plain).quickNotRun)
        assertEquals(null, RedMemory.NONE.quickNotRun)
        assertEquals(null, RedMemory.of(RedState.CORRUPT).quickNotRun)
    }

    @Test
    fun `only a green full run with nothing owed is a verdict`() {
        assertTrue(RedMemory.of(RedState(false, emptySet(), false, RunPhase.FULL, RunResult.GREEN)).verdict)
        assertFalse(RedMemory.of(RedState(false, emptySet(), false, RunPhase.FULL, RunResult.RUNNING)).verdict)
        assertFalse(RedMemory.of(RedState(true, emptySet(), false, RunPhase.QUICK, RunResult.GREEN)).verdict)
    }
}
