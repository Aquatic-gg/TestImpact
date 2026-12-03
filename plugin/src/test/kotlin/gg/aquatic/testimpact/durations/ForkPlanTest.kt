package gg.aquatic.testimpact.durations

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ForkPlanTest {

    private fun entries(vararg millis: Long) =
        millis.mapIndexed { i, ms -> DurationEntry("C$i", ms, DurationResult.GREEN, 1) }

    private fun decide(
        entries: List<DurationEntry>,
        own: Int = 1,
        cores: Int = 8,
        free: Int = 8,
        notForkSafe: List<String> = emptyList(),
        recheck: Boolean = false,
    ) = ForkPlan.decide(entries, own, cores, free, notForkSafe, recheck)

    @Test
    fun `evenly sized classes use as many forks as the time allows`() {
        val decision = decide(entries(10_000, 10_000, 10_000, 10_000))

        assertEquals(ForkDecision(4, ForkReason.COMPUTED), decision)
    }

    @Test
    fun `never above the cores and never above the free cores`() {
        val many = entries(*LongArray(20) { 10_000 })

        assertEquals(4, decide(many, cores = 4, free = 4).forks)
        assertEquals(2, decide(many, cores = 8, free = 2).forks)
        assertTrue(decide(many, cores = 8, free = 99).forks <= 8)
    }

    @Test
    fun `no free core keeps the own count and says so`() {
        val decision = decide(entries(10_000, 10_000, 10_000, 10_000), free = 1)

        assertEquals(ForkDecision(1, ForkReason.NO_FREE_CORES), decision)
    }

    @Test
    fun `an own count above one wins`() {
        assertEquals(ForkDecision(3, ForkReason.OWN_SETTING), decide(entries(10_000, 10_000, 10_000, 10_000), own = 3))
    }

    @Test
    fun `no history keeps the own count`() {
        assertEquals(ForkDecision(1, ForkReason.NO_HISTORY), decide(emptyList()))
        assertEquals(ForkDecision(1, ForkReason.NO_HISTORY), decide(entries(0, 0)))
    }

    @Test
    fun `a long pole of half the total or more bounds the run`() {
        assertEquals(ForkDecision(1, ForkReason.LONG_POLE_BOUND), decide(entries(20_000, 10_000, 10_000)))
        assertEquals(ForkDecision(1, ForkReason.LONG_POLE_BOUND), decide(entries(30_000)))
    }

    @Test
    fun `a short total is not worth a fork`() {
        assertEquals(ForkDecision(1, ForkReason.TOO_SHORT), decide(entries(1_000, 1_000, 1_000, 1_000)))
    }

    @Test
    fun `the class count caps the forks`() {
        assertEquals(3, decide(entries(10_000, 10_000, 10_000)).forks)
    }

    @Test
    fun `a not fork-safe class and a recheck keep the own count`() {
        val even = entries(10_000, 10_000, 10_000, 10_000)

        assertEquals(ForkDecision(1, ForkReason.NOT_FORK_SAFE), decide(even, notForkSafe = listOf("C1")))
        assertEquals(ForkDecision(1, ForkReason.RECHECK), decide(even, recheck = true))
    }

    @Test
    fun `the running classes are the selected ones with history, or all when nothing narrows the run`() {
        val known = DurationRead.Known(1, entries(100, 200, 300).associateBy { it.className })

        assertEquals(listOf("C0", "C2"), ForkPlan.running(known, listOf("C0", "C2", "Other")).map { it.className })
        assertEquals(emptyList(), ForkPlan.running(known, listOf("Other")))
        assertEquals(listOf("C0", "C1", "C2"), ForkPlan.running(known, emptyList()).map { it.className })
    }

    @Test
    fun `a nonsensical machine is clamped`() {
        val decision = decide(entries(10_000, 10_000, 10_000, 10_000), cores = 0, free = -5)

        assertEquals(1, decision.forks)
    }
}
