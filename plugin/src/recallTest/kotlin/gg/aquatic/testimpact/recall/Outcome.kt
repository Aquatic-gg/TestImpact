package gg.aquatic.testimpact.recall

/** How one mutant ended; only [CAUGHT] and [ESCAPED] take part in recall. */
internal enum class Outcome {
    /** The mutated project did not compile. */
    STILLBORN,

    /** The full run stayed as green as the baseline. */
    SURVIVED,

    /** A test task failed or timed out without failures that could be attributed to a test class. */
    UNATTRIBUTED,

    /** Every class the full run failed in was also run by the selection. */
    CAUGHT,

    /** The full run failed in a class the selection did not run. */
    ESCAPED,

    /** An escape whose failure did not reproduce on a second full run. */
    FLAKY,
}
