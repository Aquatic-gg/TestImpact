package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.seed.SeedRules
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DurationSummaryTest {
    private fun known(vararg entries: DurationEntry) =
        DurationRead.Known(5, entries.associateBy { it.className })

    private fun entry(name: String, millis: Long, runs: Long = 1, minMs: Long = millis, maxMs: Long = millis) =
        DurationEntry(name, millis, DurationResult.GREEN, 1, 0, runs, minMs, maxMs, 0, 0)

    @Test
    fun `a dominant class is the long pole with its share`() {
        val pole = DurationSummary.longPole(known(entry("a.Big", 7100), entry("a.B", 2000), entry("a.C", 900)))
        assertEquals(LongPole("a.Big", 7100, 10_000, 71), pole)
    }

    @Test
    fun `a tie goes to the smaller name and the share rounds down`() {
        val pole = DurationSummary.longPole(known(entry("b.B", 100), entry("a.A", 100), entry("c.C", 100)))
        assertEquals(LongPole("a.A", 100, 300, 33), pole)
    }

    @Test
    fun `no classes and zero times give no share`() {
        assertNull(DurationSummary.longPole(known()))
        assertEquals(0, DurationSummary.longPole(known(entry("a.A", 0)))?.sharePercent)
    }

    @Test
    fun `alwaysRun lists matching classes with the cost per run`() {
        val rules = SeedRules.of(emptyList(), listOf("app.Smoke*"))
        val cost = DurationSummary.alwaysRun(
            known(entry("app.SmokeA", 300, runs = 4), entry("app.SmokeB", 200, runs = 2), entry("app.Other", 9000)),
            rules,
        )
        assertEquals(
            AlwaysRunCost(500, listOf(AlwaysRunEntry("app.SmokeA", 300, 4), AlwaysRunEntry("app.SmokeB", 200, 2))),
            cost,
        )
    }

    @Test
    fun `alwaysRun is null without a match or without rules`() {
        val data = known(entry("app.A", 10))
        assertNull(DurationSummary.alwaysRun(data, SeedRules.NONE))
        assertNull(DurationSummary.alwaysRun(data, SeedRules.of(emptyList(), listOf("other.*"))))
    }

    @Test
    fun `spread needs two runs, a factor of two and one second`() {
        val data = known(
            entry("a.Flagged", 1000, runs = 2, minMs = 500, maxMs = 1000),
            entry("b.OneRun", 5000, runs = 1, minMs = 100, maxMs = 5000),
            entry("c.Narrow", 1999, runs = 3, minMs = 1000, maxMs = 1999),
            entry("d.Short", 999, runs = 3, minMs = 100, maxMs = 999),
            entry("e.Edge", 2000, runs = 2, minMs = 1000, maxMs = 2000),
        )
        assertEquals(
            listOf(Spread("a.Flagged", 500, 1000, 2), Spread("e.Edge", 1000, 2000, 2)),
            DurationSummary.spread(data),
        )
        assertTrue(DurationSummary.spread(known()).isEmpty())
    }
}
