package gg.aquatic.testimpact.results

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap

/**
 * A digest per classpath library. A jar in the Gradle module cache is named by the SHA-1 of its content in its
 * parent directory (`modules-2/files-2.1/<group>/<artifact>/<version>/<sha1>/<file>`), which is used without reading
 * the file; any other regular file is hashed and the result is remembered per path, size and modification time. A
 * path that is not a regular file (a directory, a missing file, an unreadable one) has no digest, so the task is not
 * cacheable. At most [maxEntries] results are remembered; the memory is dropped when it is full.
 */
internal class LibraryDigest(private val maxEntries: Int = DEFAULT_MAX_ENTRIES) {
    private data class Stamp(val path: String, val size: Long, val modified: Long)

    private val memo = ConcurrentHashMap<Stamp, String>()

    fun of(path: Path): String? {
        val file = path.toAbsolutePath().normalize()
        return try {
            val attributes = Files.readAttributes(file, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (!attributes.isRegularFile) return null
            cacheDirectoryHash(file)?.let { return "sha1:$it" }
            val stamp = Stamp(file.toString(), attributes.size(), attributes.lastModifiedTime().toMillis())
            memo[stamp] ?: hash(file).also {
                if (memo.size >= maxEntries) memo.clear()
                memo[stamp] = it
            }
        } catch (e: IOException) {
            null
        }
    }

    private fun hash(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return "sha256:" + HexFormat.of().formatHex(digest.digest())
    }

    private fun cacheDirectoryHash(file: Path): String? {
        val directory = file.parent ?: return null
        val name = directory.fileName?.toString() ?: return null
        if (!SHA1.matches(name)) return null
        val files = directory.parent?.parent?.parent?.parent ?: return null
        val inCache = files.fileName?.toString() == FILES_DIRECTORY &&
            files.parent?.fileName?.toString() == MODULES_DIRECTORY
        return if (inCache) name.lowercase() else null
    }

    private companion object {
        const val DEFAULT_MAX_ENTRIES = 4096
        const val BUFFER = 64 * 1024
        const val MODULES_DIRECTORY = "modules-2"
        const val FILES_DIRECTORY = "files-2.1"
        val SHA1 = Regex("[0-9a-fA-F]{40}")
    }
}
