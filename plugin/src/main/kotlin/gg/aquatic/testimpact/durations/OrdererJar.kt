package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.gradle.internal.AtomicFile
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * The jar with the class orderer that runs inside the test JVM. It ships as a resource of the plugin and is copied out
 * once per content: the file name carries the first eight hex digits of its SHA-256, so a plugin update gets a new file
 * and an unchanged one is reused.
 */
internal object OrdererJar {
    private const val RESOURCE = "gg/aquatic/testimpact/testimpact-orderer.jar"
    private const val NAME_DIGITS = 8
    private const val NAME_PREFIX = "testimpact-orderer-"

    /**
     * The jar as a classpath entry. Only the name is worked out, the file is not touched, so the entry does not depend
     * on a file check that the configuration cache would have to remember and the file may be missing (after `clean`)
     * when the cache entry is reused; [OrderClasses] writes it before the tests start. An empty list when the resource
     * is missing, so that the build is not stopped by it ([OrderClasses] then runs the task unordered).
     */
    fun entries(directory: Path): List<File> = try {
        listOf(target(directory, resource()).toFile())
    } catch (_: IOException) {
        emptyList()
    }

    /**
     * @return the jar inside [directory]
     * @throws IOException when the resource is missing or the copy cannot be written
     */
    fun extract(directory: Path): Path {
        val bytes = resource()
        val target = target(directory, bytes)
        if (Files.isRegularFile(target) && Files.size(target) == bytes.size.toLong() && Files.readAllBytes(target).contentEquals(bytes)) {
            return target
        }
        AtomicFile.write(target, bytes)
        return target
    }

    private fun resource(): ByteArray = OrdererJar::class.java.classLoader.getResourceAsStream(RESOURCE)?.use { it.readBytes() }
        ?: throw IOException("the orderer jar is missing from the plugin")

    private fun target(directory: Path, bytes: ByteArray): Path {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hash = digest.joinToString("") { "%02x".format(it) }
        return directory.resolve("$NAME_PREFIX${hash.take(NAME_DIGITS)}.jar")
    }
}
