package gg.aquatic.testimpact.cache

import gg.aquatic.testimpact.cache.internal.CacheCodec
import gg.aquatic.testimpact.cache.internal.CacheFiles
import gg.aquatic.testimpact.cache.internal.CorruptCacheException
import gg.aquatic.testimpact.cache.internal.Decoded
import gg.aquatic.testimpact.graph.ClassFacts
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Class facts keyed by content only, shared by every checkout of one repository on this machine: a pack per class
 * root under `<base>/v<format>/<repoId>/`. A pack holds no file stats, which belong to one checkout, so a checkout
 * that has none of its own still skips parsing every class it already finds in a pack. A pack of another plugin
 * version or format, a damaged one and a missing one are all the same miss. The first write of a build sweeps the whole
 * tier: packs unused for seven days go, and each repository directory keeps its newest [maxPacks].
 *
 * @param base directory of the shared tier, below the Gradle user home.
 * @param repoId id of the repository the packs belong to.
 * @param settingsDir directory the keys of roots inside it are relative to, so two checkouts agree on a key.
 */
internal class SharedFacts(
    private val base: Path,
    private val repoId: String,
    private val settingsDir: Path,
    private val stamp: CacheStamp = CacheStamp.current,
    private val maxFileBytes: Long = CacheFiles.MAX_FILE_BYTES,
    private val maxPacks: Int = MAX_PACKS,
    private val log: (String) -> Unit = {},
) {
    private val dir: Path = base.resolve("v${stamp.formatVersion}").resolve(repoId)
    private val trimmed = AtomicBoolean(false)

    /** The key of the pack of [root]: the repository and the path inside [settingsDir], or the whole path outside it. */
    fun key(root: Path): String {
        val normal = root.toAbsolutePath().normalize()
        val home = settingsDir.toAbsolutePath().normalize()
        val path = if (normal.startsWith(home)) home.relativize(normal).toString() else normal.toString()
        return repoId + "/" + path.replace('\\', '/')
    }

    /** Whether a pack for [key] is on disk. */
    fun exists(key: String): Boolean = Files.isRegularFile(dir.resolve(fileName(key)))

    /** The facts of the pack for [key]; null when there is none or it cannot be trusted. */
    fun load(key: String): Map<ContentKey, ClassFacts>? {
        val file = dir.resolve(fileName(key))
        val bytes = CacheFiles.read(file, log) ?: return null
        val decoded = try {
            CacheCodec.decode(bytes, stamp, key)
        } catch (e: CorruptCacheException) {
            Decoded.Rejected("malformed: ${e.message}")
        } catch (e: RuntimeException) {
            Decoded.Rejected("unreadable: ${e.javaClass.simpleName}: ${e.message}")
        }
        return when (decoded) {
            is Decoded.Entries -> decoded.entries.also { touchWhenOld(file) }
            is Decoded.Rejected -> {
                log("shared class facts for $key ignored: ${decoded.reason}")
                null
            }
        }
    }

    /** Writes [entries] as the pack for [key]; false when it is too large or could not be written. */
    fun store(key: String, entries: Map<ContentKey, ClassFacts>): Boolean {
        val bytes = CacheCodec.encode(stamp, key, entries)
        if (bytes.size > maxFileBytes) {
            log("shared class facts for $key not written: ${bytes.size} bytes is larger than $maxFileBytes")
            return false
        }
        val written = CacheFiles.writeAtomically(dir, fileName(key), bytes, log)
        if (written && trimmed.compareAndSet(false, true)) trim()
        return written
    }

    /** Sweeps every `v<format>/<repoId>` directory of the tier, not only this one: other repositories and formats age out too. */
    private fun trim() {
        val now = Instant.now()
        try {
            Files.newDirectoryStream(base, "v*").use { formats ->
                for (format in formats) {
                    if (!Files.isDirectory(format)) continue
                    Files.newDirectoryStream(format).use { repos -> repos.forEach { if (Files.isDirectory(it)) trim(it, now) } }
                }
            }
        } catch (_: IOException) {
        }
    }

    private fun trim(repo: Path, now: Instant) {
        CacheFiles.housekeep(repo, now)
        try {
            val packs = Files.newDirectoryStream(repo, "*${CacheFiles.CACHE_SUFFIX}").use { stream ->
                stream.mapNotNull { path ->
                    try {
                        path to Files.getLastModifiedTime(path).toInstant()
                    } catch (_: IOException) {
                        null
                    }
                }
            }
            for ((path, _) in packs.sortedByDescending { it.second }.drop(maxPacks)) {
                try {
                    Files.deleteIfExists(path)
                } catch (_: IOException) {
                }
            }
            if (repo != dir) Files.deleteIfExists(repo)
        } catch (_: IOException) {
            // not empty, or a writer is using it
        }
    }

    private fun touchWhenOld(file: Path) {
        try {
            if (Files.getLastModifiedTime(file).toInstant().plus(TOUCH_AFTER).isBefore(Instant.now())) {
                Files.setLastModifiedTime(file, FileTime.from(Instant.now()))
            }
        } catch (_: IOException) {
        }
    }

    internal companion object {
        const val MAX_PACKS: Int = 256
        private val TOUCH_AFTER: Duration = Duration.ofDays(1)

        fun fileName(key: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            return digest.copyOf(16).joinToString("") { "%02x".format(it) } + CacheFiles.CACHE_SUFFIX
        }
    }
}
