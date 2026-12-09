package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode

/** One way of running the selecting build that the recall harness measures: [selection] is the plugin mode it covers. */
internal interface HarnessMode {
    val id: String
    val selection: SelectionMode

    /** Whether the selecting build runs with the incremental narrowing on. */
    val incremental: Boolean

    /** Whether the selecting build runs with the result cache on, as a first run; see [BuildRuns.cached]. */
    val resultCache: Boolean get() = false

    /** The mutants this mode measures out of the [planned] ones, in order. */
    fun sample(planned: List<Mutant>): List<Mutant>

    /** Like [sample], for a mode whose mutants depend on what the project holds. */
    fun sample(planned: List<Mutant>, environment: ModeEnvironment): List<Mutant> = sample(planned)

    /** Like [sample], for a mode whose mutants depend on what its [ready] state decided, such as the files it edits. */
    fun sample(planned: List<Mutant>, environment: ModeEnvironment, ready: PreparedMode): List<Mutant> = sample(planned, environment)

    /** Makes the mode ready once the unmutated tree has been primed; the harness closes the result when the run ends. */
    fun prepare(environment: ModeEnvironment): PreparedMode

    /**
     * Why what a task printed about its snapshot is not what this mode promises, or null when it is. [mutantInPrior]: the
     * mutant is in the file the scenario's prior edit changed.
     */
    fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String?
}
