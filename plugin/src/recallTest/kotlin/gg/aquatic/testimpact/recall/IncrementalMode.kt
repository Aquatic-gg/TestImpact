package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode

/** The incremental narrowing in one [scenario] of its snapshot, measured on a small sample of the planned mutants. */
internal class IncrementalMode(val scenario: IncrementalScenario) : HarnessMode {
    override val id: String = "incremental-${scenario.id}"
    override val selection: SelectionMode = SelectionMode.INCREMENTAL
    override val incremental: Boolean = true

    /**
     * A build-script, build-dependency or convention-plugin mutant is left out: a change rule runs the tasks it reaches in full, so no snapshot state is promised
     * and it is measured by the git-diff mode, where it is decided like any other full run.
     */
    override fun sample(planned: List<Mutant>): List<Mutant> {
        val measurable = planned.filter { it.kind !in SCRIPT_KINDS }
        val prior = HarnessModes.priorFile(measurable) ?: return measurable.take(SAMPLE)
        val head = measurable.take(SAMPLE)
        return head + measurable.drop(SAMPLE).filter { it.path == prior }.take(IN_PRIOR)
    }

    override fun prepare(environment: ModeEnvironment): PreparedMode = IncrementalPreparation.of(scenario, environment)

    override fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String? = scenario.expect(line, mutantInPrior)

    private companion object {
        val SCRIPT_KINDS = setOf(MutantKind.CHANGE_BUILD_SCRIPT, MutantKind.CHANGE_BUILD_DEPENDENCY, MutantKind.CHANGE_CONVENTION_PLUGIN)

        /** The first planned mutants, which take the kinds in turn, so every kind is measured while the build count stays small. */
        const val SAMPLE = 8

        /** More mutants in the file of the prior edit, where the prior edit and the mutant are one changed file. */
        const val IN_PRIOR = 2
    }
}
