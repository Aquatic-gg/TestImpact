package gg.aquatic.testimpact.durations

/**
 * What the recorded runs say about running classes in several JVMs. A class is not fork-safe when it failed in a
 * forked run and then passed alone in a single JVM: the only order of events that points at the forking. The reverse
 * may be a plain regression, so it names nothing.
 */
internal object ForkSafety {
    /** The classes that failed forked and passed single afterwards, sorted by name. */
    fun notForkSafe(known: DurationRead.Known): List<String> = known.entries.values
        .filter { it.forkedRedRun > 0 && it.singleGreenRun > it.forkedRedRun }
        .map { it.className }
        .sorted()

    /** Whether the latest recorded run was forked and left a class red, which earns the next run a single JVM. */
    fun lastRunForkedRed(known: DurationRead.Known): Boolean =
        known.run > 0 && known.entries.values.any { it.forkedRedRun == known.run }
}
