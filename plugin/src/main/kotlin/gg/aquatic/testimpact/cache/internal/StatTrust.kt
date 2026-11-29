package gg.aquatic.testimpact.cache.internal

import gg.aquatic.testimpact.graph.EntryStat
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * When an [EntryStat] may stand in for the content of a class file. A stat is recordable only when the file was
 * last touched clearly before the scan started, so an edit that keeps size and time cannot hide inside the file
 * system's timestamp granularity or the scan itself; a recorded stat is trusted only on exact equality.
 */
internal object StatTrust {
    private val MARGIN_NS: Long = TimeUnit.SECONDS.toNanos(3)
    private val SECOND_NS: Long = TimeUnit.SECONDS.toNanos(1)

    fun recordable(stat: EntryStat, scanStart: Instant): Boolean {
        val start = TimeUnit.SECONDS.toNanos(scanStart.epochSecond) + scanStart.nano
        val limit = start - MARGIN_NS
        if (maxOf(stat.mtimeNs, stat.ctimeNs) >= limit) return false
        if (stat.creationNs != EntryStat.NONE && stat.creationNs >= start) return false
        if (stat.ctimeNs == EntryStat.NONE && stat.mtimeNs % SECOND_NS == 0L) return false
        return true
    }

    fun matches(recorded: EntryStat, current: EntryStat): Boolean = recorded == current
}
