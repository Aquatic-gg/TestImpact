package gg.aquatic.testimpact.recall

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * What a [HarnessMode] may use to prepare itself: the unmutated [project], its builds and snapshots recorded under a
 * [PriorEdit] tag. [priorFile] is the file every prior edit changes, null when no planned mutant lies in code. Each snapshot set is
 * recorded once and shared by the modes that start from it. The second work tree is created on first use and removed by [close].
 */
internal class ModeEnvironment(
    val project: Path,
    val runs: BuildRuns,
    val priorFile: String?,
) : AutoCloseable {
    private val inProject = HashMap<String, Map<String, ByteArray>>()
    private val inWorktree = HashMap<String, Map<String, ByteArray>>()
    private var worktree: Path? = null
    private var worktreeRuns: BuildRuns? = null

    /** The snapshots a green incremental build of this project leaves with the prior edit [tag] in place; empty when it left none. */
    fun snapshotsAt(tag: String): Map<String, ByteArray> = inProject.getOrPut(tag) { record(project, runs, tag) }

    /** Like [snapshotsAt], recorded in a second work tree of the project; empty when the run cannot build one. */
    fun snapshotsInWorktree(tag: String): Map<String, ByteArray> = inWorktree.getOrPut(tag) {
        val other = worktreeRuns ?: open() ?: return emptyMap()
        record(checkNotNull(worktree), other, tag)
    }

    private fun open(): BuildRuns? {
        val path = project.resolveSibling(project.fileName.toString() + "-worktree")
        val other = runs.forWorktree(path) ?: return null
        try {
            RecallGit.run(project, "worktree", "add", "--detach", path.toString(), "HEAD")
            worktree = path
            other.prime()
        } catch (_: IllegalStateException) {
            abandon(path)
            return null
        } catch (_: IOException) {
            abandon(path)
            return null
        }
        worktreeRuns = other
        return other
    }

    /** Removes what a failed [open] left: the git registration, if it got that far, and the directory. */
    private fun abandon(path: Path) {
        try {
            RecallGit.run(project, "worktree", "remove", "--force", path.toString())
        } catch (_: IllegalStateException) {
            // never registered, or already gone: the directory is deleted below
        } catch (_: IOException) {
            // git itself could not start
        }
        Workspace.deleteTree(path)
        worktree = null
    }

    private fun record(root: Path, builds: BuildRuns, tag: String): Map<String, ByteArray> {
        val prior = priorFile ?: return emptyMap()
        val file = root.resolve(prior)
        val original = Files.readAllBytes(file)
        Files.write(file, PriorEdit.apply(original, tag))
        try {
            builds.restoreSnapshots(emptyMap())
            builds.selecting(true)
            return builds.snapshots()
        } finally {
            Files.write(file, original)
            builds.restoreSnapshots(emptyMap())
        }
    }

    override fun close() {
        val path = worktree ?: return
        try {
            RecallGit.run(project, "worktree", "remove", "--force", path.toString())
        } catch (_: IllegalStateException) {
            // best effort: the tree is deleted below, and the whole project goes with its workspace
        }
        Workspace.deleteTree(path)
        worktree = null
    }
}
