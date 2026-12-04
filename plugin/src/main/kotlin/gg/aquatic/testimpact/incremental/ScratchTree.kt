package gg.aquatic.testimpact.incremental

import org.gradle.api.logging.Logging
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Deletes a scratch worktree directory that git could not remove. Links never lead out of the tree: a symlink or a Windows
 * junction (any entry that is not a plain directory or file, or whose real path is outside the tree) is deleted itself and
 * never entered, so the folder it points at keeps its files.
 */
internal object ScratchTree {

    private const val ATTEMPTS = 5
    private const val RETRY_MILLIS = 100L
    private const val BUDGET_MILLIS = 2_000L
    private val logger = Logging.getLogger(ScratchTree::class.java)

    fun delete(
        root: Path,
        budgetMillis: Long = BUDGET_MILLIS,
        clock: () -> Long = System::nanoTime,
        sleeper: (Long) -> Unit = Thread::sleep,
    ) {
        val deadline = clock() + budgetMillis * 1_000_000L
        fun remove(path: Path) = remove(path, deadline, clock, sleeper)
        val realRoot = try {
            root.toRealPath()
        } catch (e: IOException) {
            logger.info("TestImpact: {} could not be resolved for deletion ({})", root, e.message)
            return
        }
        try {
            Files.walkFileTree(
                root,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (attrs.isOther || !inside(dir, realRoot)) {
                            remove(dir)
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        remove(file)
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        remove(dir)
                        return FileVisitResult.CONTINUE
                    }
                },
            )
        } catch (e: IOException) {
            logger.info("TestImpact: {} could not be listed for deletion ({})", root, e.message)
        }
    }

    private fun inside(dir: Path, realRoot: Path): Boolean = try {
        dir.toRealPath().startsWith(realRoot)
    } catch (_: IOException) {
        false
    }

    /** A file another process still holds open (Windows) is retried briefly; what stays is reported by the caller. */
    private fun remove(path: Path, deadline: Long, clock: () -> Long, sleeper: (Long) -> Unit) {
        for (attempt in 1..ATTEMPTS) {
            try {
                Files.deleteIfExists(path)
                return
            } catch (_: NoSuchFileException) {
                return
            } catch (_: IOException) {
                if (attempt == ATTEMPTS || Files.isDirectory(path) && !isEmpty(path)) return
                // Past the one deadline of the whole deletion a file is tried once and left for the next run.
                if (clock() - deadline >= 0) return
                // An interrupted cleanup stops retrying; what stays is reclaimed by the next run.
                if (Thread.currentThread().isInterrupted) return
                try {
                    sleeper(RETRY_MILLIS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }

    private fun isEmpty(directory: Path): Boolean = try {
        Files.list(directory).use { it.findAny().isEmpty }
    } catch (_: IOException) {
        false
    }
}
