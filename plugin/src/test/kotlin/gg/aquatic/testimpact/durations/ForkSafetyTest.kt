package gg.aquatic.testimpact.durations

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForkSafetyTest {

    private fun known(run: Long, vararg entries: DurationEntry) = DurationRead.Known(run, entries.associateBy { it.className })

    private fun entry(name: String, forkedRedRun: Long, singleGreenRun: Long, run: Long = 5) =
        DurationEntry(name, 100, DurationResult.GREEN, run, forks = 2, forkedRedRun = forkedRedRun, singleGreenRun = singleGreenRun)

    @Test
    fun `red forked then green single is named and sorted`() {
        val read = known(6, entry("B", 3, 4), entry("A", 2, 6), entry("C", 0, 0))

        assertEquals(listOf("A", "B"), ForkSafety.notForkSafe(read))
    }

    @Test
    fun `green single then red forked names nothing`() {
        assertEquals(emptyList(), ForkSafety.notForkSafe(known(6, entry("A", 5, 3))))
    }

    @Test
    fun `a version 1 entry with unknown forks names nothing`() {
        val v1 = DurationEntry("A", 100, DurationResult.RED, 3)

        assertEquals(emptyList(), ForkSafety.notForkSafe(known(3, v1)))
    }

    @Test
    fun `a forked red in the latest run asks for a recheck`() {
        assertTrue(ForkSafety.lastRunForkedRed(known(5, entry("A", 5, 0), entry("B", 0, 0))))
    }

    @Test
    fun `an older forked red or none asks for nothing`() {
        assertFalse(ForkSafety.lastRunForkedRed(known(6, entry("A", 5, 0))))
        assertFalse(ForkSafety.lastRunForkedRed(known(5, entry("A", 0, 0))))
        assertFalse(ForkSafety.lastRunForkedRed(known(0, entry("A", 0, 0))))
    }
}
