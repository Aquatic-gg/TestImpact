package gg.aquatic.testimpact.recall

/** An observation with its [outcome]; [broken] are the classes the mutant failed that the baseline did not, [missed] those the selection skipped. */
internal data class ClassifiedMutant(
    val observation: MutantObservation,
    val outcome: Outcome,
    val broken: Set<String>,
    val missed: Set<String>,
) {
    val isKilled: Boolean get() = outcome == Outcome.CAUGHT || outcome == Outcome.ESCAPED
}
