package gg.aquatic.testimpact.recall

/**
 * Outcome of the oracle build. [results] are keyed by task (`module:task`). [compiled] is false when a compile task failed.
 * [inconclusive] marks a build that failed without a failing test, or ran past its time budget.
 */
internal data class FullRun(
    val compiled: Boolean,
    val results: Map<String, TestResults>,
    val inconclusive: Boolean = false,
) {
    val failing: Set<String> get() = results.values.flatMapTo(linkedSetOf()) { it.failing }
}
