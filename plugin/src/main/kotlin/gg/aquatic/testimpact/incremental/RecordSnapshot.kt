package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.escalation.state.RedStateFile
import gg.aquatic.testimpact.escalation.state.RunResult
import gg.aquatic.testimpact.fallback.FullRunCheck
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.FilterFingerprint
import gg.aquatic.testimpact.gradle.internal.TaskKey
import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.api.file.RegularFile
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant

/**
 * Runs after a Test task finished and records the tree its selection measured as verified, but only when nothing
 * doubts that: the watched run and the measured tree belong to this task (two tasks can share a snapshot file), the
 * selection gate let the selection apply, the file that was applied is the one the tree was measured
 * for, the whole suite ended green, no red memory is owed, the filter is the one the tree was measured under, and every
 * changed file still has the content it had when the selection ran.
 *
 * A red run throws before this action, and a task that is up to date, restored from the cache or skipped runs no action,
 * so none of them gets here. It never fails the build.
 */
internal class RecordSnapshot(
    private val selection: Provider<RegularFile>,
    private val inputs: Provider<SelectionInputsService>,
    private val snapshotFile: File,
    private val stateFile: File,
    private val fullRun: FullRunCheck,
    private val baselineDir: File,
    private val settingsDir: File,
    private val buildTreePath: String,
) : Action<Task> {
    override fun execute(task: Task) {
        val test = task as? Test ?: return
        val logger = Logging.getLogger(RecordSnapshot::class.java)
        val miss = try {
            promote(test, Instant.now())
        } catch (e: Exception) {
            logger.warn("TestImpact {}: the snapshot could not be recorded, the next run measures from the git base ({}: {})", test.path, e.javaClass.simpleName, e.message)
            return
        }
        when {
            miss == null -> {
                logger.info("TestImpact {}: snapshot recorded in {}", test.path, snapshotFile)
                publishQuietly(test, logger)
            }
            miss == WRITE_FAILED ->
                logger.warn("TestImpact {}: the snapshot could not be written to {}, the next run measures from the git base", test.path, snapshotFile)
            else -> logger.info("TestImpact {}: no snapshot recorded ({})", test.path, miss)
        }
    }

    private fun publishQuietly(test: Test, logger: Logger) {
        val why = try {
            publish(test, Instant.now())
        } catch (e: Exception) {
            "${e.javaClass.simpleName}: ${e.message}"
        }
        if (why == null) logger.info("TestImpact {}: baseline published in {}", test.path, baselineDir)
        else logger.info("TestImpact {}: no baseline published ({})", test.path, why)
    }

    /**
     * Shares the tree that [promote] just recorded with the other worktrees of the repository, when that tree is the
     * merge base itself: a full run, no changed file, and a work tree that still has no change at the merge base.
     *
     * @return null when the baseline was written, otherwise why not
     * @throws Exception when the full-run check cannot read the selection file
     */
    internal fun publish(test: Test, now: Instant): String? {
        val service = inputs.get()
        val candidate = service.candidate(snapshotFile.toPath()) ?: return "the selection measured no tree"
        val tree = candidate.snapshot
        if (!fullRun.isFull(test)) return "the run did not cover every test class"
        if (tree.entries.isNotEmpty()) return "the tree differs from the merge base"
        val key = BaselineKey.of(candidate, settingsDir.toPath(), buildTreePath, service::repoId)
        val repoId = key.repoId ?: return "the project is in no git repository"
        val head = service.cleanHeadOf(candidate.top) ?: return "the work tree has a change"
        if (head != tree.mergeBase) return "HEAD is not the merge base"
        val record = BaselineRecord(repoId, key.build, tree.mergeBase, tree.copy(writtenAt = now.toString()))
        return if (BaselineStore.write(baselineDir.toPath(), record, now)) null else "the baseline could not be written"
    }

    /**
     * @return null when the snapshot was written, otherwise why it was not: a short phrase, or [WRITE_FAILED].
     * @throws java.io.IOException when the selection file cannot be read
     */
    internal fun promote(test: Test, now: Instant): String? {
        val service = inputs.get()
        val path = snapshotFile.toPath()
        val listener = service.watched(path) ?: return "the run was not watched"
        if (listener.task != test.path) return "the run watched under this snapshot file belongs to another task"
        if (service.resultOffer(TaskKey.of(buildTreePath, test.name))?.let { it.reused > 0 } == true) return "classes were reused from the result cache"
        if (!listener.selectionApplied) return "the selection did not apply to the task"
        val candidate = service.candidate(path) ?: return "the selection measured no tree"
        if (candidate.snapshot.task != test.path) return "the tree under this snapshot file was measured for another task"
        val applied = ContentHash.sha256(Files.readAllBytes(selection.get().asFile.toPath()))
        if (applied != candidate.snapshot.selection) return "the selection file is not the one the tree was measured for"
        if (!listener.sawGreenRun) return "the run was not green end to end"
        val red = RedStateFile.read(stateFile.toPath())
        if (red.fullRunRequired || red.unknownFailure || red.isCorrupt() || (red.lastResult != null && red.lastResult != RunResult.GREEN)) {
            return "a green run of every class is still owed"
        }
        if (FilterFingerprint.of(test) != candidate.snapshot.filter) return "the test filter changed"
        val hash = ContentHash(candidate.top)
        for (entry in candidate.snapshot.entries) {
            val current = hash.of(entry.newPath ?: entry.oldPath.orEmpty())
            if (current != entry.content) return "a changed file was edited during the run"
        }
        return if (SnapshotFile.write(path, candidate.snapshot.copy(writtenAt = now.toString()))) null else WRITE_FAILED
    }

    companion object {
        const val WRITE_FAILED: String = "write failed"
    }
}
