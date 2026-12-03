package gg.aquatic.testimpact.durations

/**
 * Turns the recorded durations of the classes a run starts into a fork count. The count never exceeds the cores or the
 * idle cores and never drops below the task's own; whatever the data says, no rule here changes which classes run.
 */
internal object ForkPlan {
    /** A class holding at least this share of the total, in percent, bounds the run: more forks cannot shorten it. */
    const val LONG_POLE_SHARE = 50L

    /** The least recorded time worth one fork. */
    const val MIN_FORK_MS = 5_000L

    /**
     * The recorded entries of the classes a run really executes: the [selected] ones, or every recorded class when no
     * selection narrows the run (empty [selected]). Selected classes without history are absent.
     */
    fun running(known: DurationRead.Known, selected: Collection<String>): List<DurationEntry> =
        if (selected.isEmpty()) known.entries.values.toList() else selected.mapNotNull { known.entries[it] }

    /**
     * @param entries the recorded entries of the classes that will run; classes without history are absent and count 0 ms
     * @param ownForks the `maxParallelForks` the task has
     * @param cores the processors of the machine
     * @param freeCores the processors that are idle right now
     * @param notForkSafe the classes recorded as failing only when forked
     * @param lastRunForkedRed whether the last recorded run was forked and had a red class
     */
    fun decide(
        entries: Collection<DurationEntry>,
        ownForks: Int,
        cores: Int,
        freeCores: Int,
        notForkSafe: Collection<String>,
        lastRunForkedRed: Boolean,
    ): ForkDecision {
        val own = ownForks.coerceAtLeast(1)
        if (own > 1) return ForkDecision(own, ForkReason.OWN_SETTING)
        val total = entries.sumOf { it.millis }
        val pole = entries.maxOfOrNull { it.millis } ?: 0L
        if (entries.isEmpty() || total <= 0 || pole <= 0) return ForkDecision(own, ForkReason.NO_HISTORY)
        if (notForkSafe.isNotEmpty()) return ForkDecision(own, ForkReason.NOT_FORK_SAFE)
        if (lastRunForkedRed) return ForkDecision(own, ForkReason.RECHECK)
        if (pole * 100 >= total * LONG_POLE_SHARE) return ForkDecision(own, ForkReason.LONG_POLE_BOUND)
        val maxForks = cores.coerceAtLeast(1)
        val free = freeCores.coerceIn(1, maxForks)
        val byPole = (total + pole - 1) / pole
        val byTime = total / MIN_FORK_MS
        val wanted = minOf(byPole, byTime, entries.size.toLong(), maxForks.toLong()).toInt()
        val k = minOf(wanted, free)
        if (k > own) return ForkDecision(k, ForkReason.COMPUTED)
        return ForkDecision(own, if (wanted > own) ForkReason.NO_FREE_CORES else ForkReason.TOO_SHORT)
    }
}
