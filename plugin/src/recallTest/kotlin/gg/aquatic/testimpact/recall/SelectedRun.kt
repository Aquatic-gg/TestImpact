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

    /**
     * The run without the records of the tasks of which the oracle [full] ran no test class, such as the `test` task of a smoke
     * module whose only class is tagged out of it. Such a task has nothing to select and never reaches the actions that record
     * a run history or a snapshot, so a first-run fallback or a missing snapshot on it says nothing about the plugin. A task the
     * oracle left no results for at all (a custom report location, a JVM that died) is not known to be idle and keeps its records.
     */
    fun withoutIdleTasks(full: FullRun): SelectedRun =
        copy(records = records.filterKeys { task -> full.results[task]?.executed?.isEmpty() != true })
}
