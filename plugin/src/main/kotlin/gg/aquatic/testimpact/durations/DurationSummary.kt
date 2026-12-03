package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.seed.SeedRules

/** The class that sets the wall time of a single-JVM run: its time, the [totalMs] of all classes and its share of it. */
internal data class LongPole(val className: String, val durationMs: Long, val totalMs: Long, val sharePercent: Int)

/** One `alwaysRun` class: its latest recorded time and how many runs measured it. */
internal data class AlwaysRunEntry(val className: String, val durationMs: Long, val runs: Long)

/** The recorded cost of the classes matching `alwaysRun`: [totalMsPerRun] is the sum of their latest times. */
internal data class AlwaysRunCost(val totalMsPerRun: Long, val entries: List<AlwaysRunEntry>)

/** A class whose recorded times vary between [minMs] and [maxMs] over [runs] runs. */
internal data class Spread(val className: String, val minMs: Long, val maxMs: Long, val runs: Long)

/** What the recorded durations of one Test task say, derived without side effects. */
internal object DurationSummary {
    const val SPREAD_FACTOR = 2L
    const val SPREAD_MIN_MS = 1_000L

    /** The slowest class (ties by name) with its share of the summed latest times, or null without classes. */
    fun longPole(known: DurationRead.Known): LongPole? {
        val pole = known.entries.values.sortedWith(compareByDescending<DurationEntry> { it.millis }.thenBy { it.className })
            .firstOrNull() ?: return null
        val total = totalMs(known)
        val share = if (total <= 0) 0 else (100 * pole.millis / total).toInt()
        return LongPole(pole.className, pole.millis, total, share)
    }

    /** The sum of the latest recorded time of every class: the cost of one single-JVM run of all of them. */
    fun totalMs(known: DurationRead.Known): Long = known.entries.values.sumOf { it.millis }

    /** The classes matching [rules] by name, or null when none does. */
    fun alwaysRun(known: DurationRead.Known, rules: SeedRules): AlwaysRunCost? {
        val matching = rules.alwaysRun(known.entries.keys).map { known.entries.getValue(it) }
        if (matching.isEmpty()) return null
        return AlwaysRunCost(
            matching.sumOf { it.millis },
            matching.map { AlwaysRunEntry(it.className, it.millis, it.runs) },
        )
    }

    /** Classes measured at least twice whose largest time is at least twice the smallest and at least one second. */
    fun spread(known: DurationRead.Known): List<Spread> = known.entries.values
        .filter { it.runs >= 2 && it.maxMs >= SPREAD_FACTOR * it.minMs && it.maxMs >= SPREAD_MIN_MS }
        .sortedBy { it.className }
        .map { Spread(it.className, it.minMs, it.maxMs, it.runs) }
}
