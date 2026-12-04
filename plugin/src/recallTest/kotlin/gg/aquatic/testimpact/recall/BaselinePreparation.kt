package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.incremental.BaselineRunResult
import gg.aquatic.testimpact.incremental.BaselineRunner
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The state of [BaselineMode]: the baseline runner has published the baseline of the project at [commit] from a green full build in
 * a scratch worktree, as `testImpactBaseline` does for a developer, and a second work tree
 * [root] of the same commit builds the mutants without any history or snapshot of its own, so its selections start from that
 * baseline. Both use a TestKit directory of their own, so the baseline is not seen by the builds of the other modes.
 */
internal class BaselinePreparation private constructor(
    override val root: Path?,
    override val builds: BuildRuns?,
    private val commit: String?,
    private val source: Path,
    private val kit: Path,
    override val fault: String?,
) : PreparedMode {

    override fun touches(mutant: Mutant): Boolean = false

    override fun expect(line: IncrementalLine): String? = when {
        commit == null -> null
        line.baseline == commit -> null
        line.baseline == null -> "${BaselineMode.id}: expected a baseline of $commit, the task used a snapshot of its own"
        else -> "${BaselineMode.id}: expected a baseline of $commit, saw ${line.baseline}"
    }

    override fun enter() {
        builds?.forget()
    }

    override fun exit() {}

    override fun close() {
        val path = root
        if (path != null) {
            try {
                RecallGit.run(source, "worktree", "remove", "--force", path.toString())
            } catch (_: IllegalStateException) {
                // best effort: the tree is deleted below, and the whole project goes with its workspace
            }
            Workspace.deleteTree(path)
            dropBranch(source)
        }
        Workspace.deleteTree(kit)
    }

    companion object {
        private const val BRANCH = "recall-baseline"
        private const val SUFFIX = ".baseline"

        fun of(environment: ModeEnvironment): BaselinePreparation {
            val source = environment.project
            val kit = source.resolveSibling(source.fileName.toString() + "-baseline-kit")
            val publisher = environment.runs.inKit(source, kit)
                ?: return unready(source, kit, "this run cannot build with a TestKit directory of its own")
            val launch = publisher.launcher()
                ?: return unready(source, kit, "this run cannot start the nested build of the baseline runner")
            val worktree = source.resolveSibling(source.fileName.toString() + "-baseline")
            try {
                val result = BaselineRunner(launch = launch).run(source, kit, null, listOf("test"))
                val commit = when (result) {
                    is BaselineRunResult.Failed -> {
                        val notes = publisher.lastNotes()
                        val said = if (notes.isEmpty()) "" else " (" + notes.joinToString("; ") + ")"
                        return unready(source, kit, "the baseline runner failed: ${result.reason}$said")
                    }
                    is BaselineRunResult.Published -> result.commit
                }
                if (!published(kit, commit)) return unready(source, kit, "the baseline runner left no baseline for $commit")
                RecallGit.run(source, "worktree", "add", "-b", BRANCH, worktree.toString(), commit)
                val builds = publisher.forWorktree(worktree) ?: return abandon(source, worktree, kit, "no builds for the second work tree")
                return BaselinePreparation(worktree, builds, commit, source, kit, null)
            } catch (e: IllegalStateException) {
                return abandon(source, worktree, kit, "the priming build failed: ${e.message}")
            } catch (e: IOException) {
                return abandon(source, worktree, kit, "the priming build failed: ${e.message}")
            }
        }

        /** Whether the Gradle user home of [kit] holds a baseline recorded at [commit]. */
        fun published(kit: Path, commit: String): Boolean {
            val store = kit.resolve("caches").resolve("testimpact").resolve("baseline")
            if (!Files.isDirectory(store)) return false
            return Files.walk(store).use { paths ->
                paths.anyMatch { it.fileName.toString().endsWith("-$commit$SUFFIX") }
            }
        }

        private fun unready(source: Path, kit: Path, fault: String): BaselinePreparation =
            BaselinePreparation(null, null, null, source, kit, fault)

        private fun abandon(source: Path, worktree: Path, kit: Path, fault: String): BaselinePreparation {
            try {
                RecallGit.run(source, "worktree", "remove", "--force", worktree.toString())
            } catch (_: IllegalStateException) {
                // never registered, or already gone: the directory is deleted below
            }
            Workspace.deleteTree(worktree)
            dropBranch(source)
            return unready(source, kit, fault)
        }

        private fun dropBranch(source: Path) {
            try {
                RecallGit.run(source, "branch", "-D", BRANCH)
            } catch (_: IllegalStateException) {
                // never created
            }
        }
    }
}
