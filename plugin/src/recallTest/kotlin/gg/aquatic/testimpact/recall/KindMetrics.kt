package gg.aquatic.testimpact.recall

/**
 * Counts and ratios of one mutant kind, or of all kinds when [kind] is null. Killed is caught plus escaped. Ratios are null
 * when their denominator is zero.
 */
internal data class KindMetrics(
    val kind: MutantKind?,
    val mutants: Int,
    val stillborn: Int,
    val survived: Int,
    val unattributed: Int,
    val killed: Int,
    val caught: Int,
    val escaped: Int,
    val flaky: Int,
    val fullFallback: Int,
    val recall: Double?,
    val precision: Double?,
    val saving: Double?,
) {
    /** Share of the killed mutants whose tasks all ran in full. */
    val fullShare: Double? get() = if (killed == 0) null else fullFallback.toDouble() / killed

    companion object {
        fun of(kind: MutantKind?, results: List<ClassifiedMutant>): KindMetrics {
            fun count(outcome: Outcome) = results.count { it.outcome == outcome }
            val killed = results.filter { it.isKilled }
            val caught = count(Outcome.CAUGHT)
            val executedOfKilled = killed.sumOf { it.observation.executed.size }
            val hitOfKilled = killed.sumOf { it.observation.executed.intersect(it.broken).size }
            val compiled = results.filter { it.outcome != Outcome.STILLBORN }
            val candidates = compiled.sumOf { it.observation.candidates }
            return KindMetrics(
                kind = kind,
                mutants = results.size,
                stillborn = count(Outcome.STILLBORN),
                survived = count(Outcome.SURVIVED),
                unattributed = count(Outcome.UNATTRIBUTED),
                killed = killed.size,
                caught = caught,
                escaped = count(Outcome.ESCAPED),
                flaky = count(Outcome.FLAKY),
                fullFallback = killed.count { it.observation.fullFallback },
                recall = if (killed.isEmpty()) null else caught.toDouble() / killed.size,
                precision = if (executedOfKilled == 0) null else hitOfKilled.toDouble() / executedOfKilled,
                saving = if (candidates == 0) null else 1.0 - compiled.sumOf { it.observation.executed.size }.toDouble() / candidates,
            )
        }
    }
}
