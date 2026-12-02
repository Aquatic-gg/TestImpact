package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangedFile

/** The outcome of comparing the tree of a run with the snapshot of the last green one. */
internal sealed interface SnapshotComparison {
    /** The snapshot is usable: [delta] holds the files whose state differs from it, in the order of the diff. */
    data class Used(val delta: List<ChangedFile>) : SnapshotComparison

    /** The snapshot cannot be trusted for this run; [reason] is one of the stable ids of [SnapshotDelta]. */
    data class Ignored(val reason: String) : SnapshotComparison
}
