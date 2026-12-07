package gg.aquatic.testimpact.recall

/**
 * Outcome of the oracle build. [results] are keyed by task (`module:task`). [compiled] is false when a compile task failed.
 * [inconclusive] marks a build that failed without a failing test, or ran past its time budget, or failed with a failure no
 * task owns; [notes] name the latter.
 */
internal data class FullRun(
    val compiled: Boolean,
    val results: Map<String, TestResults>,
    val inconclusive: Boolean = false,
    val notes: List<String> = emptyList(),
) {
    val failing: Set<String> get() = results.values.flatMapTo(linkedSetOf()) { it.failing }
}
