package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.escalation.state.RedState

/** Decides whether the snapshot of the last green run may narrow this run, and which files differ from it. */
internal object SnapshotDelta {
    const val PLUGIN_VERSION: String = "plugin-version"
    const val TASK: String = "task"
    const val BASE: String = "base"
    const val TOOLCHAIN: String = "toolchain"
    const val SETTINGS: String = "settings"
    const val FILTER: String = "filter"
    const val LEFT_DIFF: String = "left-diff"
    const val RED_MEMORY: String = "red-memory"

    /**
     * @param snapshot what the last green run verified.
     * @param candidate the tree of this run; its header is compared and its entries line up one to one with [files].
     * @param files the changed files of the full git diff, in the order of the entries of [candidate].
     * @param red the red memory of the task: a full run that is still owed makes the snapshot unusable.
     */
    fun compare(
        snapshot: TreeSnapshot,
        candidate: TreeSnapshot,
        files: List<ChangedFile>,
        red: RedState,
    ): SnapshotComparison {
        require(files.size == candidate.entries.size) { "every changed file needs its entry" }
        headerMismatch(snapshot, candidate)?.let { return SnapshotComparison.Ignored(it) }
        val current = candidate.entries.mapTo(HashSet()) { it.oldPath to it.newPath }
        if (snapshot.entries.any { (it.oldPath to it.newPath) !in current }) return SnapshotComparison.Ignored(LEFT_DIFF)
        if (red.fullRunRequired || red.unknownFailure || red.isCorrupt()) return SnapshotComparison.Ignored(RED_MEMORY)
        val verified = snapshot.entries.toHashSet()
        val delta = files.filterIndexed { index, _ ->
            val entry = candidate.entries[index]
            entry.content == ContentHash.OPAQUE || entry.output == OutputFingerprint.OPAQUE || entry !in verified
        }
        return SnapshotComparison.Used(delta)
    }

    private fun headerMismatch(snapshot: TreeSnapshot, candidate: TreeSnapshot): String? = when {
        snapshot.pluginVersion != candidate.pluginVersion -> PLUGIN_VERSION
        snapshot.task != candidate.task -> TASK
        snapshot.baseRef != candidate.baseRef || snapshot.baseCommit != candidate.baseCommit ||
            snapshot.mergeBase != candidate.mergeBase -> BASE
        snapshot.toolchain != candidate.toolchain -> TOOLCHAIN
        snapshot.settings != candidate.settings -> SETTINGS
        snapshot.filter != candidate.filter -> FILTER
        else -> null
    }
}
