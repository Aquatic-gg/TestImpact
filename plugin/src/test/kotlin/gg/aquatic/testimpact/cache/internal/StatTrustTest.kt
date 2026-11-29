package gg.aquatic.testimpact.cache.internal

import gg.aquatic.testimpact.graph.EntryStat
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class StatTrustTest {
    private val start: Instant = Instant.parse("2026-01-01T12:00:00Z")
    private val startNs = TimeUnit.SECONDS.toNanos(start.epochSecond)

    private fun seconds(s: Long, nanos: Long = 0) = startNs + TimeUnit.SECONDS.toNanos(s) + nanos

    private fun stat(mtime: Long, ctime: Long = EntryStat.NONE, creation: Long = EntryStat.NONE) =
        EntryStat("A.class", 10, mtime, ctime, creation, 1, 2, EntryStat.NONE, EntryStat.NONE)

    @Test
    fun `an old file with a sub-second mtime is recordable`() {
        assertTrue(StatTrust.recordable(stat(seconds(-60, 5)), start))
    }

    @Test
    fun `a file touched within the margin is not recordable`() {
        assertFalse(StatTrust.recordable(stat(seconds(-2, 5)), start))
        assertFalse(StatTrust.recordable(stat(seconds(-3)), start))
        assertTrue(StatTrust.recordable(stat(seconds(-4, 5)), start))
    }

    @Test
    fun `a time in the future is not recordable`() {
        assertFalse(StatTrust.recordable(stat(seconds(30, 5)), start))
        assertFalse(StatTrust.recordable(stat(seconds(-60, 5), creation = seconds(1)), start))
    }

    @Test
    fun `a change time within the margin is not recordable`() {
        assertFalse(StatTrust.recordable(stat(seconds(-60, 5), ctime = seconds(-1)), start))
        assertTrue(StatTrust.recordable(stat(seconds(-60, 5), ctime = seconds(-30)), start))
    }

    @Test
    fun `a whole second mtime is only trusted with a change time`() {
        assertFalse(StatTrust.recordable(stat(seconds(-60)), start))
        assertTrue(StatTrust.recordable(stat(seconds(-60), ctime = seconds(-30)), start))
    }

    @Test
    fun `every field of the stat takes part in the match`() {
        val base = stat(seconds(-60, 5), ctime = seconds(-50), creation = seconds(-70))
        assertTrue(StatTrust.matches(base, base.copy()))
        val changed = listOf(
            base.copy(name = "B.class"),
            base.copy(size = 11),
            base.copy(mtimeNs = base.mtimeNs + 1),
            base.copy(ctimeNs = base.ctimeNs + 1),
            base.copy(creationNs = base.creationNs + 1),
            base.copy(dev = 3),
            base.copy(ino = 3),
            base.copy(containerSize = 5),
            base.copy(crc = 5),
        )
        for (other in changed) assertFalse(StatTrust.matches(base, other), "$other")
    }
}
