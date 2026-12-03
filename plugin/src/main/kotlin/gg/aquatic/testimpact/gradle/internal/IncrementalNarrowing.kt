package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.gradle.TaskOutcome
import gg.aquatic.testimpact.gradle.TaskSelection
import gg.aquatic.testimpact.incremental.BaselineRef
import gg.aquatic.testimpact.incremental.SnapshotCandidate
import gg.aquatic.testimpact.incremental.SnapshotComparison
import gg.aquatic.testimpact.incremental.SnapshotDelta
import gg.aquatic.testimpact.incremental.TreeSnapshot
import gg.aquatic.testimpact.select.SeedSet
import gg.aquatic.testimpact.select.Selection

/**
 * Refines the selection of the full git diff with the snapshot of the last green run. The first selection and decision
 * stay the reference: the full-run rules already judged the full diff, and the first selection is kept whenever the
 * snapshot cannot be used or the first answer is one the narrowing must not touch (an unknown selection, unreadable
 * class files, a class the plugin does not recognise as a test).
 */
internal object IncrementalNarrowing {
    /**
     * @property decision what the task runs.
     * @property selection the narrowed selection, null when the first one stays.
     * @property seeds the seeds of [selection], null with it.
     */
    class Narrowed(
        val decision: TaskSelection,
        val selection: Selection?,
        val seeds: SeedSet?,
        val outcome: IncrementalOutcome,
    )

    /**
     * @param first the selection over the full diff.
     * @param firstDecision the decision made from [first].
     * @param candidate the tree of this run.
     * @param files the changed files of the full diff, in the order of the entries of [candidate].
     * @param stored the snapshot of the last green run with its id, null when there is none or it cannot be read.
     * @param red the red memory of the task.
     * @param select selects over the changed files that differ from the snapshot.
     * @param decide decides from the narrowed selection; the changed files of the decision stay the full list.
     * @param baseline set when [stored] is the baseline of the merge base, not a snapshot of this checkout.
     */
    fun narrow(
        first: Selection,
        firstDecision: TaskSelection,
        candidate: SnapshotCandidate,
        files: List<ChangedFile>,
        stored: Pair<TreeSnapshot, String>?,
        red: RedState,
        select: (List<ChangedFile>) -> Pair<SeedSet, Selection>,
        decide: (Selection) -> TaskSelection,
        baseline: BaselineRef? = null,
    ): Narrowed {
        val gitDiff = (first as? Selection.Known)?.tests?.size
        if (stored == null) return keep(firstDecision, IncrementalOutcome(IncrementalOutcome.State.NONE, gitDiffSelected = gitDiff))
        val (snapshot, id) = stored
        fun ignored(reason: String) = keep(
            firstDecision,
            IncrementalOutcome(
                IncrementalOutcome.State.IGNORED, reason, id, snapshot.writtenAt, gitDiffSelected = gitDiff, baseline = baseline,
            ),
        )
        refusal(first, firstDecision)?.let { return ignored(it) }
        return when (val comparison = SnapshotDelta.compare(snapshot, candidate.snapshot, files, red)) {
            is SnapshotComparison.Ignored -> ignored(comparison.reason)
            is SnapshotComparison.Used -> {
                // The first selection ran over exactly these files (a baseline has no entries to subtract), so it is the answer.
                val (seeds, second) = if (comparison.delta == files) null to first else select(comparison.delta)
                when {
                    second !is Selection.Known -> ignored(IncrementalOutcome.SELECTION_UNKNOWN)
                    second.unreadable.isNotEmpty() -> ignored(IncrementalOutcome.UNREADABLE)
                    else -> Narrowed(
                        decide(second),
                        second,
                        seeds,
                        IncrementalOutcome(
                            IncrementalOutcome.State.USED, null, id, snapshot.writtenAt, comparison.delta.map { it.path }, gitDiff,
                            baseline,
                        ),
                    )
                }
            }
        }
    }

    private fun keep(decision: TaskSelection, outcome: IncrementalOutcome) = Narrowed(decision, null, null, outcome)

    private fun refusal(first: Selection, decision: TaskSelection): String? = when {
        first !is Selection.Known -> IncrementalOutcome.SELECTION_UNKNOWN
        first.unreadable.isNotEmpty() -> IncrementalOutcome.UNREADABLE
        decision.outcome == TaskOutcome.SELECTED || decision.outcome == TaskOutcome.EMPTY -> null
        decision.fullRule == FullRunRule.WIDE_CHANGE.id -> null
        else -> decision.fullRule ?: IncrementalOutcome.SELECTION_UNKNOWN
    }
}
