package gg.aquatic.testimpact.smoke

/** The outcome of a whole recall run over [planned] mutants; [discarded] ones did not compile and prove nothing. */
internal class SmokeRecallRun(
    val planned: List<SmokeMutant>,
    val measurements: List<SmokeMeasurement>,
    val discarded: List<SmokeMutant>,
    val minutes: Double,
) {
    fun count(oracle: SmokeOracle, outcome: SmokeVerdict.Outcome): Int = measurements.count { it.verdict(oracle).outcome == outcome }

    fun categoryCount(category: SmokeCategory): Int = measurements.count { category in it.mutant.categories }

    fun correctSkips(oracle: SmokeOracle, category: SmokeCategory): Int =
        measurements.count { category in it.mutant.categories && it.verdict(oracle).outcome == SmokeVerdict.Outcome.CORRECT_SKIP }

    fun figures(): SmokeRecallFigures = SmokeRecallFigures(
        mutants = measurements.size,
        escapes = SmokeOracle.entries.associateWith { count(it, SmokeVerdict.Outcome.ESCAPE) },
        overRuns = SmokeOracle.entries.associateWith { count(it, SmokeVerdict.Outcome.OVER_RUN) },
        correctSkips = SmokeOracle.entries.associateWith { count(it, SmokeVerdict.Outcome.CORRECT_SKIP) },
    )

    fun text(): String = buildString {
        appendLine("smoke recall: ${figures().sentence()}")
        appendLine("planned ${planned.size}, measured ${measurements.size}, discarded ${discarded.size} (did not compile), ${"%.1f".format(minutes)} minutes")
        appendLine()
        for (category in SmokeCategory.entries) appendLine("category ${category.id}: ${categoryCount(category)} mutants")
        appendLine()
        for (discard in discarded) appendLine("discarded: ${discard.id}")
        for (m in measurements) {
            appendLine(
                "${m.mutant.id} [${m.mutant.categories.joinToString(",") { it.id }}] killed=${m.killed} changed=${m.changedEntries.size} " +
                    "nonClass=${m.nonClassInput} stale=${m.staleUniverse}"
            )
            for (oracle in SmokeOracle.entries) {
                val v = m.verdict(oracle)
                appendLine("    ${oracle.id}: expected ${exp(v)} answered ${v.answer} (${v.reason}) ${v.outcome}")
            }
        }
    }

    private fun exp(verdict: SmokeVerdict) = if (verdict.expectedRun) "run" else "skip"
}
