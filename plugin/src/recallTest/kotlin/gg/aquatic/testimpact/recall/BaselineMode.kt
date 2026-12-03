package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome.State
import gg.aquatic.testimpact.gradle.internal.SelectionMode

/**
 * The baseline of the merge base in a checkout that has no run history and no snapshot of its own, measured on a small sample of
 * the planned mutants. It narrows like the incremental selection, so it is that selection mode.
 */
internal object BaselineMode : HarnessMode {
    override val id: String = "baseline"
    override val selection: SelectionMode = SelectionMode.INCREMENTAL
    override val incremental: Boolean = true

    /** The first planned mutants, which take the kinds in turn, so every kind is measured while the build count stays small. */
    private const val SAMPLE = 8

    override fun sample(planned: List<Mutant>): List<Mutant> = planned.take(SAMPLE)

    override fun prepare(environment: ModeEnvironment): PreparedMode = BaselinePreparation.of(environment)

    /** The checkout holds the mutant alone, so one file differs from the baseline; the file that consumes it may make it two. */
    override fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String? = when {
        line == null -> "$id: the task printed no incremental line"
        line.state == State.USED && line.delta in 1..2 -> null
        line.state == State.USED -> "$id: expected a baseline used with 1..2 changed file(s), saw ${line.delta}"
        line.state == State.NONE -> "$id: expected the baseline to be used, saw no snapshot"
        else -> "$id: expected the baseline to be used, saw it refused (${line.reason})"
    }
}
