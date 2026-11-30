package gg.aquatic.testimpact.recall

/** Classification and metrics of a harness run; pure, so the arithmetic is testable without a build. */
internal class RecallScore private constructor(val results: List<ClassifiedMutant>) {
    val total: KindMetrics = KindMetrics.of(null, results)

    /** Only kinds that have at least one mutant. */
    val perKind: Map<MutantKind, KindMetrics> = MutantKind.entries
        .map { kind -> kind to results.filter { it.observation.mutant.kind == kind } }
        .filter { (_, ofKind) -> ofKind.isNotEmpty() }
        .associate { (kind, ofKind) -> kind to KindMetrics.of(kind, ofKind) }

    /** Wide-change counterfactual over the killed mutants. */
    val wideChange: WideChangeSummary = WideChangeSummary.of(results.filter { it.isKilled }.flatMap { it.observation.wideChange })

    val escaped: List<ClassifiedMutant> = results.filter { it.outcome == Outcome.ESCAPED }

    companion object {
        /** [baselineFailures] are test classes that already fail on the unmutated project and are never held against a mutant. */
        fun of(observations: List<MutantObservation>, baselineFailures: Set<String>): RecallScore =
            RecallScore(observations.map { classify(it, baselineFailures) })

        fun classify(observation: MutantObservation, baselineFailures: Set<String>): ClassifiedMutant {
            val broken = observation.failing - baselineFailures
            val missed = broken - observation.executed
            val outcome = when {
                !observation.compiled -> Outcome.STILLBORN
                broken.isEmpty() -> if (observation.unattributed) Outcome.UNATTRIBUTED else Outcome.SURVIVED
                missed.isEmpty() -> Outcome.CAUGHT
                !observation.reproduced -> Outcome.FLAKY
                else -> Outcome.ESCAPED
            }
            return ClassifiedMutant(observation, outcome, broken, missed)
        }
    }
}
