package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.gradle.internal.AtomicFile
import org.gradle.api.logging.Logging
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.locks.LockSupport

/**
 * The baselines of every repository on this machine, below one directory in the Gradle user home. A file is
 * `v1/<repo id>/<hash of build and task>-<commit>.baseline`; every part of the name is a hash or validated hex, so no task name or
 * input can leave the directory. Nothing here throws: a store that cannot be read or written is an empty store.
 */
internal object BaselineStore {
    const val KEEP_PER_TASK: Int = 20
    val MAX_AGE: Duration = Duration.ofDays(30)
    val MAX_TEMP_AGE: Duration = Duration.ofHours(1)

    private const val VERSION = "v1"
    private const val SUFFIX = ".baseline"
    private const val TEMP_PREFIX = "testimpact-"
    private const val TEMP_SUFFIX = ".tmp"
    private const val TASK_HASH_LENGTH = 16
    private const val WRITE_ATTEMPTS = 5
    private const val RETRY_PAUSE_NANOS = 20_000_000L
    private val logger = Logging.getLogger(BaselineStore::class.java)

    /** @throws IllegalArgumentException when [repoId], [build] or [commit] is not validated hex */
    fun path(dir: Path, repoId: String, build: String, task: String, commit: String): Path {
        require(BaselineFile.isRepoId(repoId)) { "not a repository id" }
        require(BaselineFile.isBuildId(build)) { "not a build id" }
        require(BaselineFile.isCommit(commit)) { "not a commit id" }
        return dir.resolve(VERSION).resolve(repoId).resolve("${taskHash(build, task)}-$commit$SUFFIX")
    }

    /** The baseline files of [commit] in the store of [repoId], whatever their build and task; empty for an invalid id or an unreadable store. */
    fun published(dir: Path, repoId: String, commit: String): List<Path> {
        if (!BaselineFile.isRepoId(repoId) || !BaselineFile.isCommit(commit)) return emptyList()
        val repository = dir.resolve(VERSION).resolve(repoId)
        return try {
            Files.newDirectoryStream(repository, "*-$commit$SUFFIX").use { files ->
                files.filter { Files.isRegularFile(it) }.sortedBy { it.fileName.toString() }
            }
        } catch (_: NoSuchFileException) {
            emptyList()
        } catch (e: IOException) {
            logger.info("TestImpact: the baselines of {} could not be listed ({})", commit, e.message)
            emptyList()
        }
    }

    fun read(dir: Path, repoId: String, build: String, task: String, commit: String): BaselineRead = try {
        val file = path(dir, repoId, build, task, commit)
        val bytes = Files.newInputStream(file).use { it.readNBytes(BaselineFile.MAX_BYTES + 1) }
        BaselineFile.decode(bytes)?.let(BaselineRead::Found) ?: BaselineRead.Corrupt
    } catch (_: NoSuchFileException) {
        BaselineRead.Missing
    } catch (e: IOException) {
        logger.info("TestImpact: the baseline of {} could not be read ({})", task, e.message)
        BaselineRead.Missing
    } catch (e: IllegalArgumentException) {
        logger.info("TestImpact: the baseline of {} is not addressable ({})", task, e.message)
        BaselineRead.Missing
    }

    /** @return false when the record could not be written; the build goes on without it. */
    fun write(dir: Path, record: BaselineRecord, now: Instant = Instant.now()): Boolean {
        val written = try {
            val bytes = BaselineFile.encode(record)
            if (bytes == null) {
                logger.info("TestImpact {}: the baseline is not storable", record.snapshot.task)
                false
            } else {
                replace(path(dir, record.repoId, record.build, record.snapshot.task, record.commit), bytes)
                true
            }
        } catch (e: IOException) {
            logger.info("TestImpact {}: the baseline could not be written ({})", record.snapshot.task, e.message)
            false
        } catch (e: IllegalArgumentException) {
            logger.info("TestImpact {}: the baseline is not addressable ({})", record.snapshot.task, e.message)
            false
        }
        if (written) housekeeping(dir, now)
        return written
    }

    /**
     * Drops baselines older than [MAX_AGE], keeps the newest [KEEP_PER_TASK] of each task, deletes temp files older than
     * [MAX_TEMP_AGE] and empty repository directories. A file that cannot be deleted stays for the next time.
     */
    fun housekeeping(dir: Path, now: Instant = Instant.now()) {
        try {
            val root = dir.resolve(VERSION)
            if (!Files.isDirectory(root)) return
            Files.newDirectoryStream(root).use { repos -> repos.forEach { if (Files.isDirectory(it)) sweep(it, now) } }
        } catch (e: IOException) {
            logger.info("TestImpact: the baseline store could not be cleaned ({})", e.message)
        }
    }

    /**
     * Another build moving the same target over it can make a move fail on Windows; the file is then already there, so
     * a failed move counts as done once the target holds exactly [bytes].
     */
    private fun replace(file: Path, bytes: ByteArray) {
        var failure: IOException? = null
        repeat(WRITE_ATTEMPTS) {
            try {
                AtomicFile.write(file, bytes)
                return
            } catch (e: IOException) {
                failure = e
                if (holds(file, bytes)) return
                LockSupport.parkNanos(RETRY_PAUSE_NANOS)
            }
        }
        throw failure ?: IOException("the baseline could not be written")
    }

    private fun holds(file: Path, bytes: ByteArray): Boolean = try {
        Files.newInputStream(file).use { it.readNBytes(BaselineFile.MAX_BYTES + 1) }.contentEquals(bytes)
    } catch (_: IOException) {
        false
    }

    private fun sweep(repo: Path, now: Instant) {
        val files = Files.newDirectoryStream(repo).use { it.toList() }
        val aged = files.mapNotNull { file -> modified(file)?.let { file to it } }
        val baselines = ArrayList<Pair<Path, Instant>>()
        for ((file, time) in aged) {
            val name = file.fileName.toString()
            when {
                name.startsWith(TEMP_PREFIX) && name.endsWith(TEMP_SUFFIX) ->
                    if (Duration.between(time, now) > MAX_TEMP_AGE) delete(file)
                name.endsWith(SUFFIX) ->
                    if (Duration.between(time, now) > MAX_AGE) delete(file) else baselines.add(file to time)
            }
        }
        baselines.groupBy { (file, _) -> file.fileName.toString().substringBefore('-') }.values.forEach { group ->
            val newestFirst = group.sortedWith(compareByDescending<Pair<Path, Instant>> { it.second }.thenBy { it.first.fileName.toString() })
            newestFirst.drop(KEEP_PER_TASK).forEach { delete(it.first) }
        }
        try {
            Files.deleteIfExists(repo)
        } catch (_: IOException) {
            // not empty, or a writer is using it
        }
    }

    private fun modified(file: Path): Instant? = try {
        Files.getLastModifiedTime(file).toInstant()
    } catch (_: IOException) {
        null
    }

    private fun delete(file: Path) {
        try {
            Files.deleteIfExists(file)
        } catch (_: IOException) {
            // another build holds it; the next housekeeping retries
        }
    }

    private fun taskHash(build: String, task: String): String = ContentHash.sha256("$build\n$task").take(TASK_HASH_LENGTH)
}
