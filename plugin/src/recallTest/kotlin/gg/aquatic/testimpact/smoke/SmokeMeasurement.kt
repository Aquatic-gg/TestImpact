package gg.aquatic.testimpact.smoke

/** One mutant that built: what changed, whether the smoke test died, and the verdict of each oracle. */
internal class SmokeMeasurement(
    val mutant: SmokeMutant,
    val killed: Boolean,
    val changedEntries: List<String>,
    val nonClassInput: Boolean,
    val verdicts: Map<SmokeOracle, SmokeVerdict>,
    /** True when the jars the reach read were not the jars the smoke test then ran: the universe was stale. */
    val staleUniverse: Boolean,
) {
    fun verdict(oracle: SmokeOracle): SmokeVerdict = verdicts.getValue(oracle)

    val changedClasses: List<String> get() = changedEntries.mapNotNull { SmokeJars.className(it) }
}
