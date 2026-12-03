package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.gradle.internal.AtomicFile
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest

/**
 * The jar with the class orderer that runs inside the test JVM. It ships as a resource of the plugin and is copied out
 * once per content: the file name carries the first eight hex digits of its SHA-256, so a plugin update gets a new file
 * and an unchanged one is reused. Jars of the same name shape with another hash are deleted from the directory; nothing
 * else in it is touched.
 */
internal object OrdererJar {
    private const val RESOURCE = "gg/aquatic/testimpact/testimpact-orderer.jar"
    private const val NAME_DIGITS = 8
    private const val NAME_PREFIX = "testimpact-orderer-"
    private val NAME_PATTERN = Regex("""${Regex.escape(NAME_PREFIX)}[0-9a-f]{$NAME_DIGITS}\.jar""")

    /**
     * The file name of the jar, worked out without writing it: [OrdererJarTask] declares it as its output.
     *
     * @throws IOException when the resource is missing
     */
    fun fileName(): String = target(Path.of(""), resource()).fileName.toString()

    /**
     * @return the jar inside [directory]
     * @throws IOException when the resource is missing or the copy cannot be written
     */
    fun extract(directory: Path): Path {
        val bytes = resource()
        val target = target(directory, bytes)
        if (Files.isRegularFile(target) && Files.size(target) == bytes.size.toLong() && Files.readAllBytes(target).contentEquals(bytes)) {
            pruneStale(directory, target)
            return target
        }
        AtomicFile.write(target, bytes)
        pruneStale(directory, target)
        return target
    }

    private fun pruneStale(directory: Path, keep: Path) {
        try {
            Files.newDirectoryStream(directory).use { entries ->
                for (entry in entries) {
                    if (entry == keep || !NAME_PATTERN.matches(entry.fileName.toString())) continue
                    if (!Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) continue
                    try {
                        Files.deleteIfExists(entry)
                    } catch (_: IOException) {
                        // best effort: a locked old jar must not fail the task
                    }
                }
            }
        } catch (_: IOException) {
            // best effort: the directory listing is not needed for the jar itself
        } catch (_: DirectoryIteratorException) {
            // best effort: a read error while iterating is the unchecked twin of the IOException above
        }
    }

    private fun resource(): ByteArray = OrdererJar::class.java.classLoader.getResourceAsStream(RESOURCE)?.use { it.readBytes() }
        ?: throw IOException("the orderer jar is missing from the plugin")

    private fun target(directory: Path, bytes: ByteArray): Path {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hash = digest.joinToString("") { "%02x".format(it) }
        return directory.resolve("$NAME_PREFIX${hash.take(NAME_DIGITS)}.jar")
    }
}
