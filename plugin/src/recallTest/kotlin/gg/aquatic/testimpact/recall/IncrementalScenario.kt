package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome.State
import gg.aquatic.testimpact.incremental.SnapshotDelta

/**
 * A state the snapshot of a task can be in when an incremental selecting build starts. [snapshotTag] is the [PriorEdit] tag of
 * the tree the snapshot was recorded from (null: no snapshot), [treeTag] the tag of the tree the build runs on.
 */
internal enum class IncrementalScenario(val id: String, val snapshotTag: String?, val treeTag: String) {
    /** The snapshot belongs to this tree, so the mutant differs from it; a mutant outside the prior edit file may change one more file. */
    FRESH("fresh", "A", "A"),

    /** The snapshot is older than this tree: the prior edit differs as well. */
    STALE("stale", "A", "B"),

    /** There is no snapshot. */
    ABSENT("absent", null, "A"),

    /** The snapshot was recorded in another worktree of the same project. */
    OTHER_WORKTREE("other-worktree", "W", "A"),

    /** The snapshot names another base commit, so it must be refused. */
    OTHER_BASE("other-base", "A", "A");

    /**
     * Why [line], what a task printed about its snapshot, is not what this scenario promises, or null when it is.
     * [mutantInPrior]: the mutant is in the file the prior edit changed, so both changes are one file.
     */
    fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String? {
        if (line == null) return "$id: the task printed no incremental line"
        val files = if (mutantInPrior) 1 else 2
        return when (this) {
            FRESH -> if (mutantInPrior) usedWith(line, 1) else usedWithin(line, 1..2)
            STALE -> usedWith(line, files)
            ABSENT -> if (line.state == State.NONE) null else "$id: expected no snapshot, saw ${describe(line)}"
            OTHER_WORKTREE ->
                if (line.state == State.IGNORED && line.reason in ENVIRONMENT_REASONS) null else usedWith(line, files)
            OTHER_BASE ->
                if (line.state == State.IGNORED && line.reason == BASE_REASON) null else "$id: expected a snapshot refused for its base, saw ${describe(line)}"
        }
    }

    private fun usedWith(line: IncrementalLine, delta: Int): String? =
        if (line.state == State.USED && line.delta == delta) null else "$id: expected a snapshot used with $delta changed file(s), saw ${describe(line)}"

    /** A mutant consumed by the prior-edit file changes what that file compiles to, so the delta can be one more than the mutant. */
    private fun usedWithin(line: IncrementalLine, delta: IntRange): String? =
        if (line.state == State.USED && line.delta in delta) null
        else "$id: expected a snapshot used with ${delta.first}..${delta.last} changed file(s), saw ${describe(line)}"

    private fun describe(line: IncrementalLine): String = when (line.state) {
        State.USED -> "used with ${line.delta} changed file(s)"
        State.NONE -> "no snapshot"
        State.IGNORED -> "refused (${line.reason})"
    }

    private companion object {
        const val BASE_REASON = SnapshotDelta.BASE

        /** The reasons a snapshot of another worktree is refused: its toolchain, settings or filter differ from this tree's. */
        val ENVIRONMENT_REASONS = setOf(SnapshotDelta.TOOLCHAIN, SnapshotDelta.SETTINGS, SnapshotDelta.FILTER)
    }
}
