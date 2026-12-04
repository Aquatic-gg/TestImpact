package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.UnknownReason
import gg.aquatic.testimpact.change.internal.GitFailure
import gg.aquatic.testimpact.change.internal.GitRepository
import gg.aquatic.testimpact.change.internal.GitRunner
import gg.aquatic.testimpact.gradle.internal.GitCommonDir
import gg.aquatic.testimpact.gradle.internal.SelectionRun
import org.gradle.api.logging.Logging
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Duration

/**
 * Publishes the baseline of the base ref's tip: checks it out in a detached scratch worktree next to the repository, runs
 * the test tasks there through [launch] and verifies that a baseline of that commit landed in the store. The invoking
 * checkout is never touched; the only git commands are worktree add, remove and list, and nothing is fetched.
 */
internal class BaselineRunner(
    private val git: GitRunner = GitRunner(),
    private val launch: BaselineLaunch,
    private val checkoutGit: GitRunner = GitRunner(timeout = Duration.ofMinutes(CHECKOUT_MINUTES)),
    private val removeAttempts: Int = REMOVE_ATTEMPTS,
    private val removeDelay: Duration = Duration.ofSeconds(1),
) {
    private val repository = GitRepository(git)

    /**
     * @param settingsDir the settings directory of the build whose baseline is wanted
     * @param outerBaseRef the base ref the invoking build measures against (property, else the `testImpact` block), null for the default order of a selection
     */
    fun run(
        settingsDir: Path,
        gradleUserHome: Path,
        outerBaseRef: String?,
        tasks: List<String>,
        offline: Boolean = false,
        initScripts: List<String> = emptyList(),
    ): BaselineRunResult = try {
        execute(settingsDir, gradleUserHome, outerBaseRef, tasks, offline, initScripts)
    } catch (e: GitFailure) {
        BaselineRunResult.Failed("git failed: ${e.detail}")
    } catch (e: IOException) {
        BaselineRunResult.Failed("i/o error: ${e.message.orEmpty().take(MAX_DETAIL)}")
    } catch (e: IllegalArgumentException) {
        BaselineRunResult.Failed(e.message.orEmpty().take(MAX_DETAIL))
    } catch (e: InvalidPathException) {
        BaselineRunResult.Failed("unusable path: ${e.message.orEmpty().take(MAX_DETAIL)}")
    }

    private fun execute(
        settingsDir: Path,
        gradleUserHome: Path,
        outerBaseRef: String?,
        tasks: List<String>,
        offline: Boolean,
        initScripts: List<String>,
    ): BaselineRunResult {
        BaselineCommand.buildArguments(tasks, outerBaseRef, offline, initScripts)
        val top = repository.topLevel(settingsDir)?.toRealPath() ?: return failed(OUTSIDE)
        val realSettings = settingsDir.toRealPath()
        if (!realSettings.startsWith(top)) return failed(OUTSIDE)
        val relative = top.relativize(realSettings)
        val (ref, commit) = repository.baseCommit(top, outerBaseRef)
            ?: return failed("the base ref${outerBaseRef?.let { " $it" }.orEmpty()} does not resolve to a commit; fetch it first")
        // A detached scratch worktree has no branch to guess a base from: without a configured ref the nested build gets the one resolved here.
        val arguments = BaselineCommand.buildArguments(tasks, outerBaseRef ?: ref, offline, initScripts)
        val common = GitCommonDir.find(top) ?: return failed("the git directory of $top was not found")
        val repoId = GitCommonDir.repoId(common)
        val parent = top.parent ?: return failed("the repository $top has no parent directory for the scratch worktree")
        val scratch = parent.resolve(top.fileName.toString() + SCRATCH_SUFFIX)
        val store = SelectionRun.baselineDirectory(gradleUserHome.toFile()).toPath()

        Files.createDirectories(store)
        val lockFile = store.resolve("runner-$repoId.lock")
        val channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val lock = tryLock(channel)
        if (lock == null) {
            channel.close()
            return failed("another baseline run holds $lockFile")
        }
        try {
            return publish(top, scratch, relative, store, repoId, ref, commit, arguments)
        } finally {
            try {
                lock.release()
            } catch (_: IOException) {
            }
            channel.close()
        }
    }

    private fun publish(
        top: Path,
        scratch: Path,
        relative: Path,
        store: Path,
        repoId: String,
        ref: String,
        commit: String,
        arguments: List<String>,
    ): BaselineRunResult {
        val stale = reclaim(top, scratch)
        if (stale.error != null) return failed(stale.error)
        val before = snapshot(BaselineStore.published(store, repoId, commit))
        try {
            // A registration of a missing scratch directory is overridden by --force, so no prune touches another worktree's record.
            val addArguments = listOf("worktree", "add") + (if (stale.registered) listOf("--force") else emptyList()) +
                listOf("--detach", scratch.toString(), commit)
            val add = checkoutGit.run(top, addArguments)
            if (add.exitCode != 0) return failed("the scratch worktree $scratch could not be created: ${add.detail}")
            val exit = try {
                launch.launch(scratch.resolve(relative), arguments)
            } catch (e: IOException) {
                return failed("the build in the scratch worktree could not be started: ${e.message.orEmpty().take(MAX_DETAIL)}")
            } catch (e: IllegalArgumentException) {
                return failed("the build in the scratch worktree was refused: ${e.message.orEmpty().take(MAX_DETAIL)}")
            }
            val after = BaselineStore.published(store, repoId, commit)
            val written = after.count { file -> before[file.fileName.toString()] != modified(file) }
            if (exit != 0) {
                val kept = if (written == 0) "no baseline written" else "$written baseline(s) of $commit written by tasks that finished green are kept"
                return failed("the build in the scratch worktree failed (exit $exit), $kept")
            }
            if (after.isEmpty()) {
                return failed(
                    "the build in the scratch worktree succeeded but left no baseline of $commit: the plugin may not be applied on " +
                        "that commit, there may be no Test task, or a rule refused the record; rerun with --info",
                )
            }
            return BaselineRunResult.Published(commit, ref, after, written)
        } finally {
            cleanup(top, scratch)
        }
    }

    /**
     * Removes a leftover scratch worktree of an earlier run; a directory git does not list is never ours to delete.
     *
     * @property registered git still lists the scratch path although its directory is gone
     * @property error why the scratch path cannot be used
     */
    private class Reclaimed(val registered: Boolean = false, val error: String? = null)

    private fun reclaim(top: Path, scratch: Path): Reclaimed {
        val listed = listedWorktrees(top).any { same(it, scratch) }
        if (Files.exists(scratch)) {
            if (!listed) return Reclaimed(error = "$scratch exists and is not a worktree of this repository; remove it or move it away")
            removeWorktree(top, scratch)
            if (Files.exists(scratch)) return Reclaimed(error = "the leftover scratch worktree $scratch could not be removed")
            return Reclaimed(registered = listedWorktrees(top).any { same(it, scratch) })
        }
        return Reclaimed(registered = listed)
    }

    private fun cleanup(top: Path, scratch: Path) {
        // A cancelled build interrupts its task thread, and an interrupted thread makes every git call fail at once: the interrupt waits until the cleanup is done.
        val interrupted = Thread.interrupted()
        try {
            // A record git keeps for a deleted scratch directory is replaced by the next run's `worktree add --force`; pruning would touch other worktrees' records.
            removeWorktree(top, scratch)
        } catch (e: GitFailure) {
            logger.warn("TestImpact: the scratch worktree {} could not be removed by git ({})", scratch, e.detail)
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
        if (Files.exists(scratch)) logger.warn("TestImpact: the scratch worktree {} was left behind; delete it by hand", scratch)
    }

    private fun removeWorktree(top: Path, scratch: Path) {
        if (!Files.exists(scratch)) return
        // A killed nested build (cancelled outer build) may still hold the folder for a few seconds; git is given that time before the folder is deleted by hand.
        for (attempt in 1..removeAttempts) {
            val removed = checkoutGit.run(top, listOf("worktree", "remove", "--force", scratch.toString()))
            if (removed.exitCode == 0 || !Files.exists(scratch)) return
            if (attempt < removeAttempts) {
                try {
                    Thread.sleep(removeDelay.toMillis())
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        ScratchTree.delete(scratch)
    }

    private fun listedWorktrees(top: Path): List<Path> {
        val result = git.run(top, listOf("worktree", "list", "--porcelain"))
        if (result.exitCode != 0) throw GitFailure(UnknownReason.GIT_FAILED,"worktree list: ${result.detail}")
        return String(result.stdout, Charsets.UTF_8).lineSequence()
            .filter { it.startsWith("worktree ") }
            .mapNotNull {
                try {
                    Path.of(it.removePrefix("worktree ").trim())
                } catch (_: InvalidPathException) {
                    null
                }
            }
            .toList()
    }

    private fun same(a: Path, b: Path): Boolean = try {
        if (Files.exists(a) && Files.exists(b)) Files.isSameFile(a, b) else a.toAbsolutePath().normalize() == b.toAbsolutePath().normalize()
    } catch (_: IOException) {
        false
    }

    private fun snapshot(files: List<Path>): Map<String, Long?> = files.associate { it.fileName.toString() to modified(it) }

    private fun modified(file: Path): Long? = try {
        Files.getLastModifiedTime(file).toMillis()
    } catch (_: IOException) {
        null
    }

    private fun tryLock(channel: FileChannel): FileLock? = try {
        channel.tryLock()
    } catch (_: OverlappingFileLockException) {
        null
    }

    private fun failed(reason: String): BaselineRunResult.Failed = BaselineRunResult.Failed(reason)

    private companion object {
        const val CHECKOUT_MINUTES = 10L
        // Gradle force-stops a cancelled build's daemon 10 s after the cancel: git's retries and the hand deletion must be done well before.
        const val REMOVE_ATTEMPTS = 5
        const val MAX_DETAIL = 500
        const val SCRATCH_SUFFIX = ".testimpact-baseline"
        const val OUTSIDE =
            "the settings directory is outside any repository: write the baseline in place with a clean green full run (see the docs)"
        val logger = Logging.getLogger(BaselineRunner::class.java)
    }
}
