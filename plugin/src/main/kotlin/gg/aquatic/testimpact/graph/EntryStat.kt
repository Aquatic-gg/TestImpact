package gg.aquatic.testimpact.graph

import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry

/**
 * What the file system says about one class entry without reading it: a stable signature the cache compares for
 * exact equality. [ctimeNs] is [NONE] where the platform has no change time; [containerSize] and [crc] are only
 * set for a jar entry, where the times, [dev] and [ino] are those of the jar file and [size] is the entry size.
 */
internal data class EntryStat(
    val name: String,
    val size: Long,
    val mtimeNs: Long,
    val ctimeNs: Long,
    val creationNs: Long,
    val dev: Long,
    val ino: Long,
    val containerSize: Long,
    val crc: Long,
) {
    /** This jar file stat narrowed to the entry [entry]; no stat when the archive does not state size and checksum. */
    fun forJarEntry(entry: ZipEntry): EntryStat? {
        if (entry.size < 0 || entry.crc < 0) return null
        return copy(name = entry.name, size = entry.size, containerSize = size, crc = entry.crc)
    }

    companion object {
        const val NONE: Long = -1L

        private const val UNIX_VIEW = "unix"
        private const val UNIX_ATTRIBUTES = "unix:size,lastModifiedTime,ctime,creationTime,dev,ino"
        private val hasUnixView: Boolean = FileSystems.getDefault().supportedFileAttributeViews().contains(UNIX_VIEW)

        /** The stat of the regular file [file] known as [name]; [walked] backs it up where there is no unix view. */
        fun ofFile(name: String, file: Path, walked: BasicFileAttributes): EntryStat? =
            try {
                if (hasUnixView) unix(name, file) else basic(name, walked)
            } catch (_: IOException) {
                null
            } catch (_: UnsupportedOperationException) {
                basic(name, walked)
            }

        /** The stat of the jar file [jar] itself, taken before it is opened. */
        fun ofJar(jar: Path): EntryStat? =
            try {
                val name = jar.toString()
                if (hasUnixView) unix(name, jar, emptyArray()) else basic(name, Files.readAttributes(jar, BasicFileAttributes::class.java))
            } catch (_: IOException) {
                null
            } catch (_: UnsupportedOperationException) {
                null
            }

        private fun unix(name: String, file: Path, options: Array<LinkOption> = arrayOf(LinkOption.NOFOLLOW_LINKS)): EntryStat? {
            val a = Files.readAttributes(file, UNIX_ATTRIBUTES, *options)
            val size = (a["size"] as? Long) ?: return null
            val mtime = (a["lastModifiedTime"] as? FileTime) ?: return null
            return EntryStat(
                name = name,
                size = size,
                mtimeNs = nanos(mtime),
                ctimeNs = (a["ctime"] as? FileTime)?.let(::nanos) ?: NONE,
                creationNs = (a["creationTime"] as? FileTime)?.let(::nanos) ?: NONE,
                dev = (a["dev"] as? Long) ?: 0L,
                ino = (a["ino"] as? Long) ?: 0L,
                containerSize = NONE,
                crc = NONE,
            )
        }

        private fun basic(name: String, a: BasicFileAttributes): EntryStat =
            EntryStat(
                name = name,
                size = a.size(),
                mtimeNs = nanos(a.lastModifiedTime()),
                ctimeNs = NONE,
                creationNs = nanos(a.creationTime()),
                dev = 0L,
                ino = 0L,
                containerSize = NONE,
                crc = NONE,
            )

        private fun nanos(time: FileTime): Long = time.to(TimeUnit.NANOSECONDS)
    }
}
