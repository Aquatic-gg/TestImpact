package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.gradle.TaskSelection
import gg.aquatic.testimpact.incremental.SnapshotCandidate
import gg.aquatic.testimpact.select.SeedSet
import gg.aquatic.testimpact.select.Selection

/**
 * What [SelectionRun] found for one Test task.
 *
 * @property decision what the task runs: the selection task writes it, the report renders it.
 * @property detection the changes as this task sees them; null when the decision came before reading git.
 * @property seeds the seeds of [detection], null with it.
 * @property selection the selection before the decision; null when it did not run.
 * @property detectionMillis the part of `decision.analysisMillis` spent until the changes were known.
 * @property failure the exception that turned the decision into an analysis error, else null.
 * @property changeRule the rule that decided a full run from the change set and the repository, not from the
 * history of the task, so the report compares all tasks against it; null when the decision depends on the task or on
 * the selection. A `no-index` rule also depends on the class index of this task.
 * @property incremental how the snapshot of the last green run was used; null when `incremental` is off or the run was
 * decided before the snapshot could matter.
 * @property candidate the tree this selection measured; the selection task offers it to the run that may verify it.
 * @property resultCache what the result cache did; null when the setting is off or the run was decided before the
 * cache could matter.
 * @property resultKeys the result keys of the classes that run, by class; what a green run records.
 */
internal data class SelectionOutcome(
    val decision: TaskSelection,
    val detection: ChangeDetection? = null,
    val seeds: SeedSet? = null,
    val selection: Selection? = null,
    val detectionMillis: Long = 0,
    val failure: Exception? = null,
    val changeRule: FullRunRule? = null,
    val incremental: IncrementalOutcome? = null,
    val candidate: SnapshotCandidate? = null,
    val resultCache: ResultCacheOutcome? = null,
    val resultKeys: Map<String, String> = emptyMap(),
)
