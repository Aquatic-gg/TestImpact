package gg.aquatic.testimpact.recall

/**
 * Outcome of the selecting build, keyed by task (`module:task`). [problems] are filter mismatches: a class that ran although
 * the selection file did not list it, or a build that failed without any failing test.
 */
internal data class SelectedRun(
    val results: Map<String, TestResults>,
    val records: Map<String, SelectionRecord>,
    val problems: List<String> = emptyList(),
) {
    val executed: Set<String> get() = results.values.flatMapTo(linkedSetOf()) { it.executed }
}
