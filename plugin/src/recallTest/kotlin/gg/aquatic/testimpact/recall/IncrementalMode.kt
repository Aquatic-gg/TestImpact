package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode

/** The incremental narrowing in one [scenario] of its snapshot, measured on a small sample of the planned mutants. */
internal class IncrementalMode(val scenario: IncrementalScenario) : HarnessMode {
    override val id: String = "incremental-${scenario.id}"
    override val selection: SelectionMode = SelectionMode.INCREMENTAL
    override val incremental: Boolean = true

    override fun sample(planned: List<Mutant>): List<Mutant> {
        val prior = HarnessModes.priorFile(planned) ?: return planned.take(SAMPLE)
        val head = planned.take(SAMPLE)
        return head + planned.drop(SAMPLE).filter { it.path == prior }.take(IN_PRIOR)
    }

    override fun prepare(environment: ModeEnvironment): PreparedMode = IncrementalPreparation.of(scenario, environment)

    override fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String? = scenario.expect(line, mutantInPrior)

    private companion object {
        /** The first planned mutants, which take the kinds in turn, so every kind is measured while the build count stays small. */
        const val SAMPLE = 8

        /** More mutants in the file of the prior edit, where the prior edit and the mutant are one changed file. */
        const val IN_PRIOR = 2
    }
}
