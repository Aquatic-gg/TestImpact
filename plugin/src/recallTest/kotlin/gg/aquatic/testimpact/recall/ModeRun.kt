package gg.aquatic.testimpact.recall

/**
 * What one harness mode measured: its [score], the harness [faults] found on the way (filter mismatches, a state other than the
 * mode promises, a mode that could not be prepared), the mutants it was [planned] to measure and how many were [measured]. [skips] are the reasons of what it left out, which is no fault.
 */
internal class ModeRun(
    val id: String,
    val score: RecallScore,
    val faults: List<String>,
    val planned: Int,
    val measured: Int,
    val skips: List<String> = emptyList(),
)
