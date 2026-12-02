package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode

/** One way of running the selecting build that the recall harness measures: [selection] is the plugin mode it covers. */
internal interface HarnessMode {
    val id: String
    val selection: SelectionMode

    /** Whether the selecting build runs with the incremental narrowing on. */
    val incremental: Boolean

    /** The mutants this mode measures out of the [planned] ones, in order. */
    fun sample(planned: List<Mutant>): List<Mutant>

    /**
     * Why what a task printed about its snapshot is not what this mode promises, or null when it is. [mutantInPrior]: the
     * mutant is in the file the scenario's prior edit changed.
     */
    fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String?
}
