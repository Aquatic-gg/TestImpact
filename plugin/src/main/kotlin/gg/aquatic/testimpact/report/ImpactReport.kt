package gg.aquatic.testimpact.report

/** Version of the `report.json` layout; bumped only when a field is removed, renamed or changes meaning. */
internal const val REPORT_SCHEMA_VERSION = 1

/**
 * What one project's test tasks would run for the current change, and why.
 *
 * @property project path of the project the report belongs to.
 * @property forced the rule that forces every task to a full run, null when changes are mapped.
 * @property tasks sorted by task path with an ordinal comparison.
 */
internal data class ImpactReport(
    val project: String,
    val changes: Changes,
    val forced: Rule?,
    val tasks: List<Task>,
    val totals: Totals,
    val durations: Durations,
) {

    enum class State { KNOWN, UNKNOWN }

    enum class Result { SELECTED, FULL }

    /**
     * @property reason name of the change detection failure, set when [state] is unknown.
     * @property files changed files sorted by path; empty when unknown.
     */
    data class Changes(
        val state: State,
        val baseRef: String?,
        val baseCommit: String?,
        val mergeBase: String?,
        val reason: String?,
        val detail: String?,
        val files: List<File>,
    )

    /** @property kind name of the file kind: source, resource, build logic or other. */
    data class File(
        val path: String,
        val status: String,
        val kind: String,
        val classes: List<String>,
    )

    /**
     * A fixed rule that forces a full run.
     *
     * @property reason name of the selection reason.
     * @property text sentence for the reason.
     */
    data class Rule(
        val reason: String,
        val text: String,
        val detail: String,
    )

    /**
     * @property rule set when [result] is full.
     * @property counts set when [result] is selected.
     * @property tests selected test classes sorted by name; empty for a full run.
     * @property redMemory what the task remembers of red runs; independent of [result].
     * @property unreadable class files of the task that could not be read, sorted by name; also listed when a wide
     * change makes the run full, empty when the analysis never got that far.
     * @property incremental how the snapshot of the last green run was used; null when `incremental` is off or the run
     * was decided before the snapshot could matter.
     * @property resultCache what the result cache did; null when the setting is off or the run was decided before the
     * cache could matter.
     */
    data class Task(
        val path: String,
        val result: Result,
        val rule: Rule?,
        val counts: Counts?,
        val tests: List<Test>,
        val durationMs: Long,
        val redMemory: RedMemory = RedMemory.NONE,
        val unreadable: List<Unreadable> = emptyList(),
        val incremental: Incremental? = null,
        val resultCache: ResultCache? = null,
    )

    /**
     * @property state reused (classes were left out), none (the cache looked and left nothing out) or refused.
     * @property refusal why the cache did not look at the classes, set when [state] is refused.
     * @property reused the classes left out, sorted by name.
     * @property notCacheable classes that always run, counted by the reason they have no key.
     * @property blocked classes that run because they failed lately.
     * @property misses classes with a key that has not passed often enough.
     * @property tainting the classes that keep the most classes from having a key, largest count first, at most 5.
     */
    data class ResultCache(
        val state: String,
        val refusal: String?,
        val reused: List<Reused>,
        val notCacheable: Map<String, Int>,
        val blocked: Int,
        val misses: Int,
        val tainting: List<Tainting> = emptyList(),
    )

    /**
     * @property className the class that carries the reason itself.
     * @property reason `nondeterministic` or `dynamic`.
     * @property groups the groups of what it reads outside its inputs (`duration`, `clock`, `random`, `network`,
     * `container`) that block reuse; empty for `dynamic`.
     * @property apis the first call of each of those groups, as `owner.name`, in the order of [groups].
     * @property classes how many classes of the task it keeps from having a key.
     */
    data class Tainting(
        val className: String,
        val reason: String,
        val groups: List<String>,
        val apis: List<String>,
        val classes: Int,
    )

    /** @property run the build that recorded the result. @property at when. @property runs distinct builds that passed. */
    data class Reused(
        val className: String,
        val run: String,
        val at: String,
        val runs: Int,
    )

    /**
     * @property state used (the snapshot narrowed the selection), none (there was no snapshot) or ignored.
     * @property reason why an ignored snapshot was not used: a stable id.
     * @property snapshotId short id of the snapshot that was read, null when there was none.
     * @property writtenAt when that snapshot was written.
     * @property changedSinceSnapshot changed files that differ from the snapshot, set when [state] is used.
     * @property gitDiffSelected test classes the full git diff alone selects, null when that selection did not run.
     */
    data class Incremental(
        val state: String,
        val reason: String?,
        val snapshotId: String?,
        val writtenAt: String?,
        val changedSinceSnapshot: List<String>,
        val gitDiffSelected: Int?,
    )

    /** @property location the class file or `archive!/entry`, scrubbed of absolute paths. */
    data class Unreadable(
        val className: String,
        val location: String,
        val problem: String,
    )

    data class Counts(
        val selected: Int,
        val recognised: Int,
        val candidates: Int,
    )

    /**
     * @property reason name of the select reason.
     * @property changedFile the file whose change started the path.
     * @property seedClass the class the walk began at.
     * @property reachedClass the class the walk reached: the test class or a class nested in it, and for a global
     * reason the class that registers the global extension.
     * @property path edges from [seedClass] outward; each edge runs from the dependent to what it depends on.
     */
    data class Test(
        val className: String,
        val reason: String,
        val recognised: Boolean,
        val changedFile: String,
        val seedClass: String,
        val reachedClass: String,
        val path: List<Step>,
    )

    /** @property kind name of the edge kind. @property seed name of the seed kind for a hop through a name, service or resource link, else null. */
    data class Step(
        val from: String,
        val to: String,
        val kind: String,
        val seed: String? = null,
    )

    data class Totals(
        val tasks: Int,
        val fullRunTasks: Int,
        val selectedTests: Int,
        val candidates: Int,
    )

    data class Durations(
        val detectionMs: Long,
        val selectionMs: Long,
        val totalMs: Long,
    )
}
