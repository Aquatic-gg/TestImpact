package gg.aquatic.testimpact.recall

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * What a [HarnessMode] may use to prepare itself: the unmutated [project], its builds and snapshots recorded under a
 * [PriorEdit] tag. [priorFile] is the file every prior edit changes, null when no planned mutant lies in code. [keyInputs] are the
 * candidate files of each key-input edit of the result cache, see [HarnessModes.keyInputCandidates]. Each snapshot set is
 * recorded once and shared by the modes that start from it. The second work tree is created on first use and removed by [close].
 */
internal class ModeEnvironment(
    val project: Path,
    val runs: BuildRuns,
    val priorFile: String?,
    val keyInputs: Map<KeyInputEdit, List<String>> = emptyMap(),
) : AutoCloseable {
    private val inProject = HashMap<String, Map<String, ByteArray>>()
    private val inWorktree = HashMap<String, Map<String, ByteArray>>()
    private val notes = HashMap<String, List<String>>()
    private var worktree: Path? = null
    private var worktreeRuns: BuildRuns? = null
    private var worktreeFault: List<String> = emptyList()

    /** The snapshots a green incremental build of this project leaves with the prior edit [tag] in place; empty when it left none. */
    fun snapshotsAt(tag: String): Map<String, ByteArray> = inProject.getOrPut(tag) { record(project, runs, tag, tag) }

    /** Like [snapshotsAt], recorded in a second work tree of the project; empty when the run cannot build one. */
    fun snapshotsInWorktree(tag: String): Map<String, ByteArray> = inWorktree.getOrPut(tag) {
        val other = worktreeRuns ?: open() ?: return emptyMap()
        record(checkNotNull(worktree), other, tag, "worktree:$tag")
    }

    /** What the build that recorded [tag] said about its test tasks and snapshots; empty when none ran. */
    fun primeNotes(tag: String, worktree: Boolean): List<String> =
        if (worktree) notes["worktree:$tag"] ?: worktreeFault else notes[tag].orEmpty()

    private fun open(): BuildRuns? {
        val path = project.resolveSibling(project.fileName.toString() + "-worktree")
        val other = runs.forWorktree(path) ?: return null
        try {
            RecallGit.run(project, "worktree", "add", "-b", BRANCH, path.toString(), "HEAD")
            worktree = path
            val first = other.prime()
            if (!first.compiled || first.inconclusive) {
                worktreeFault = first.notes.ifEmpty {
                    listOf(if (first.compiled) "the first build of the work tree failed without a test verdict" else "the work tree does not compile")
                }
                abandon(path)
                return null
            }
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
        dropBranch()
        worktree = null
    }

    /** The work tree sits on a branch of its own: on a detached HEAD the plugin knows no base and runs everything. */
    private fun dropBranch() {
        try {
            RecallGit.run(project, "branch", "-D", BRANCH)
        } catch (_: IllegalStateException) {
            // never created
        } catch (_: IOException) {
            // git itself could not start
        }
    }

    private fun record(root: Path, builds: BuildRuns, tag: String, noteKey: String): Map<String, ByteArray> {
        val prior = priorFile ?: return emptyMap()
        val file = root.resolve(prior)
        val original = Files.readAllBytes(file)
        Files.write(file, PriorEdit.apply(original, tag))
        try {
            builds.restoreSnapshots(emptyMap())
            val recorded = builds.recording()
            notes[noteKey] = recorded.problems + builds.lastNotes()
            return if (recorded.problems.isEmpty()) builds.snapshots() else emptyMap()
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
        dropBranch()
        worktree = null
    }

    private companion object {
        const val BRANCH = "recall-other-worktree"
    }
}
