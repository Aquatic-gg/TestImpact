package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.escalation.state.RedState
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * Decides whether the baseline of a task may stand in for the snapshot of a green full run that this checkout does not
 * have. A baseline has no entries, so the delta against it is the full git diff: a wrong baseline can only skip a
 * `first-run`, never narrow the selection. Pure, so it runs without Gradle.
 */
internal object BaselineChoice {
    const val REPO: String = "baseline-repo"
    const val BUILD: String = "baseline-build"
    const val COMMIT: String = "baseline-commit"
    const val BASE_REF: String = "baseline-base-ref"
    const val ENTRIES: String = "baseline-entries"
    const val AGE: String = "baseline-age"
    const val CORRUPT: String = "baseline-corrupt"

    private const val SHORT_COMMIT = 12

    /**
     * @param read what the store holds for the merge base of [candidate].
     * @param candidate the tree of this run.
     * @param repoId the repository of this build, null when it has none.
     * @param build the [BuildIdentity] of this build.
     * @param files the changed files of the full diff, in the order of the entries of [candidate].
     * @param red the red memory of the task.
     */
    fun choose(
        read: BaselineRead,
        candidate: SnapshotCandidate,
        repoId: String?,
        build: String,
        files: List<ChangedFile>,
        red: RedState,
        now: Instant,
    ): BaselineDecision {
        if (repoId == null) return BaselineDecision.Absent
        val record = when (read) {
            BaselineRead.Missing -> return BaselineDecision.Absent
            BaselineRead.Corrupt -> return BaselineDecision.Refused(CORRUPT)
            is BaselineRead.Found -> read.record
        }
        val snapshot = record.snapshot
        val tree = candidate.snapshot
        refusal(record, tree, repoId, build, now)?.let { return BaselineDecision.Refused(it) }
        // The merge base is the same commit, so a base tip that moved since is no reason to refuse.
        val normalized = snapshot.copy(baseCommit = tree.baseCommit)
        return when (val comparison = SnapshotDelta.compare(normalized, tree, files, red)) {
            is SnapshotComparison.Ignored -> BaselineDecision.Refused(comparison.reason)
            is SnapshotComparison.Used -> BaselineDecision.Accepted(normalized, BaselineRef(record.commit, snapshot.writtenAt))
        }
    }

    /** The text of the `first-run` detail that names why the baseline of [commit] was not used. */
    fun note(commit: String, reason: String): String = "baseline ${commit.take(SHORT_COMMIT)} refused: $reason"

    private fun refusal(record: BaselineRecord, tree: TreeSnapshot, repoId: String, build: String, now: Instant): String? {
        val snapshot = record.snapshot
        val written = try {
            Instant.parse(snapshot.writtenAt)
        } catch (_: DateTimeParseException) {
            return CORRUPT
        }
        return when {
            record.repoId != repoId -> REPO
            record.build != build -> BUILD
            record.commit != tree.mergeBase -> COMMIT
            snapshot.baseRef != tree.baseRef -> BASE_REF
            snapshot.entries.isNotEmpty() -> ENTRIES
            written.isAfter(now) || written.isBefore(now.minus(BaselineStore.MAX_AGE)) -> AGE
            else -> null
        }
    }
}
