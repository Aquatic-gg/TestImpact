package gg.aquatic.testimpact.gradle.internal

/**
 * How the last green run of a Test task was used by one selection, for the console line and the report.
 *
 * @property state whether the snapshot narrowed the selection, did not exist, or was refused.
 * @property reason why the snapshot was refused: a stable id, set exactly for [State.IGNORED].
 * @property snapshotId short id of the snapshot file that was read, null when there was none.
 * @property writtenAt when that snapshot was written.
 * @property delta paths of the changed files that differ from the snapshot, set for [State.USED].
 * @property gitDiffSelected how many test classes the full git diff alone selects, null when that selection did not
 * run to the end.
 */
internal data class IncrementalOutcome(
    val state: State,
    val reason: String? = null,
    val snapshotId: String? = null,
    val writtenAt: String? = null,
    val delta: List<String> = emptyList(),
    val gitDiffSelected: Int? = null,
) {
    enum class State { USED, NONE, IGNORED }

    /** The text after `incremental: ` on the console; [changed] is the size of the full diff, null when unknown. */
    fun describe(changed: Int?): String = when (state) {
        State.NONE -> "no snapshot, measured from the git base"
        State.IGNORED -> "snapshot $snapshotId not used ($reason), measured from the git base"
        State.USED -> {
            val of = changed?.let { " of $it" }.orEmpty()
            val git = gitDiffSelected?.let { ", the git diff would select $it" }.orEmpty()
            "compared with snapshot $snapshotId of $writtenAt: ${delta.size}$of changed files differ$git"
        }
    }

    companion object {
        const val SELECTION_UNKNOWN: String = "selection-unknown"
        const val UNREADABLE: String = "unreadable"
    }
}
