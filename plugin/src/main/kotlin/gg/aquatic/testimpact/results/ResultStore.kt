package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.gradle.internal.AtomicFile
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.HexFormat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The shared record of green test classes, kept under one directory per repository in the Gradle user home so every
 * worktree of the repository reads and writes it:
 *
 * - `g/<first two hex of key>/<key>`: a green entry for a result key, counting the distinct builds that passed;
 * - `r/<first two hex of sha256(class)>/<sha256(class)>`: a red mark, written when the class failed in any key.
 *
 * The store is untrusted input: every read is bounded and refuses links, and a file that is corrupt, foreign or
 * unreadable is a miss. The first such problem of a build is reported once through [warn]; nothing else is, and
 * nothing here throws. Every write goes through [AtomicFile], so a reader never sees half a file; two processes that
 * race can lose an increment, which only lowers a count. [runId] names this build: it raises a count once, however
 * many tasks or re-executions record the same key.
 */
internal class ResultStore(
    private val root: Path,
    private val repoId: String,
    private val runId: String,
    private val now: () -> Instant = Instant::now,
    private val warn: (String) -> Unit = {},
    private val maxAge: Duration = MAX_AGE,
    private val maxBytes: Long = MAX_BYTES,
) {
    private val warned = AtomicBoolean()
    private val housekept = AtomicBoolean()
    private val repository: Path = root.resolve(repoId)

    /** The green entry of [key] when it was recorded inside the age window, else null. */
    fun green(key: String): ResultEntry? {
        if (!isKey(key)) return null
        val entry = read(greenFile(key)) ?: return null
        return entry.takeIf { !it.at.isBefore(now().minus(maxAge)) }
    }

    /** Records a pass of [key] by [task]; the count rises only when the last recording was another build. */
    fun recordGreen(key: String, task: String) {
        if (!isKey(key)) return
        val file = greenFile(key)
        val previous = read(file)
        if (previous != null && previous.runId == runId) return
        val runs = if (previous == null) 1 else minOf(previous.runs + 1, ResultEntry.MAX_RUNS)
        write(file, ResultEntry(repoId, runs, runId, now(), task))
    }

    /** Records that [className] failed in this build; it stays blocked for the age window. */
    fun markRed(className: String, task: String) {
        write(redFile(className), ResultEntry(repoId, 1, runId, now(), task))
    }

    /** True when [className] failed inside the age window or its mark cannot be trusted. */
    fun isRed(className: String): Boolean {
        val file = redFile(className)
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return false
        val entry = read(file) ?: return true
        return !entry.at.isBefore(now().minus(maxAge))
    }

    /**
     * Deletes files older than the age window, then the oldest files until the store is under its size bound, over
     * every repository in the store. Runs once per store instance; a leftover temp file of another process is spared
     * for an hour.
     */
    fun housekeep() {
        if (!housekept.compareAndSet(false, true)) return
        try {
            val files = ArrayList<Stored>()
            walk(files)
            val current = now()
            val live = ArrayList<Stored>(files.size)
            for (file in files) {
                val expired = file.modified.isBefore(current.minus(if (file.isTemp) TEMP_GRACE else maxAge))
                if (expired) delete(file.path) else if (!file.isTemp) live.add(file)
            }
            var total = live.sumOf { it.size }
            for (file in live.sortedBy { it.modified }) {
                if (total <= maxBytes) break
                delete(file.path)
                total -= file.size
            }
        } catch (e: IOException) {
            warnOnce("cannot clean the store at $root: ${e.javaClass.simpleName}")
        }
    }

    private class Stored(val path: Path, val size: Long, val modified: Instant, val isTemp: Boolean)

    private fun walk(into: MutableList<Stored>) {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) {
                    val name = file.fileName.toString()
                    val temp = name.startsWith("testimpact-") && name.endsWith(".tmp")
                    into.add(Stored(file, attrs.size(), attrs.lastModifiedTime().toInstant(), temp))
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
        })
    }

    private fun delete(file: Path) {
        try {
            Files.deleteIfExists(file)
            try {
                file.parent?.let(Files::deleteIfExists)
            } catch (e: DirectoryNotEmptyException) {
                return
            }
        } catch (e: IOException) {
            warnOnce("cannot delete ${file.fileName} from the store: ${e.javaClass.simpleName}")
        }
    }

    private fun read(file: Path): ResultEntry? {
        try {
            val attributes = Files.readAttributes(file, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (!attributes.isRegularFile) return reject(file, "not a regular file")
            if (attributes.size() > ResultEntry.MAX_BYTES) return reject(file, "larger than ${ResultEntry.MAX_BYTES} bytes")
            val bytes = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(ResultEntry.MAX_BYTES + 1) }
            return ResultEntry.parse(bytes, repoId)
        } catch (e: NoSuchFileException) {
            return null
        } catch (e: AccessDeniedException) {
            return null
        } catch (e: IllegalArgumentException) {
            return reject(file, e.message ?: "invalid")
        } catch (e: IOException) {
            return reject(file, "unreadable (${e.javaClass.simpleName})")
        }
    }

    private fun write(file: Path, entry: ResultEntry) {
        try {
            AtomicFile.write(file, entry.encode())
        } catch (e: AccessDeniedException) {
            if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) warnOnce("cannot write to the store at $root: access denied")
        } catch (e: IOException) {
            warnOnce("cannot write to the store at $root: ${e.javaClass.simpleName}")
        }
    }

    private fun reject(file: Path, why: String): ResultEntry? {
        warnOnce("ignoring the store entry ${file.fileName}: $why")
        return null
    }

    private fun warnOnce(message: String) {
        if (warned.compareAndSet(false, true)) warn("TestImpact result cache: $message; affected classes run normally.")
    }

    private fun greenFile(key: String): Path = repository.resolve("g").resolve(key.substring(0, 2)).resolve(key)

    private fun redFile(className: String): Path {
        val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(className.toByteArray(Charsets.UTF_8)))
        return repository.resolve("r").resolve(hash.substring(0, 2)).resolve(hash)
    }

    private fun isKey(key: String): Boolean = KEY.matches(key)

    companion object {
        val MAX_AGE: Duration = Duration.ofDays(14)
        const val MAX_BYTES: Long = 256L * 1024 * 1024
        private val TEMP_GRACE: Duration = Duration.ofHours(1)
        private val KEY = Regex("[0-9a-f]{64}")
    }
}
