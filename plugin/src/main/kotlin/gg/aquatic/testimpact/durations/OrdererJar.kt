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

    /** Whether [file] is a copy of the jar written by [extract]. */
    fun isOrdererJar(file: File): Boolean = file.name.startsWith(NAME_PREFIX) && file.extension == "jar"

    /**
     * The jar as a classpath entry: extracted when the classpath is read, an empty list when that fails so that the
     * build is not stopped by it ([OrderClasses] then runs the task unordered).
     */
    fun entries(directory: Path): List<File> = try {
        listOf(extract(directory).toFile())
    } catch (_: IOException) {
        emptyList()
    }

    /**
     * @return the jar inside [directory]
     * @throws IOException when the resource is missing or the copy cannot be written
     */
    fun extract(directory: Path): Path {
        val bytes = OrdererJar::class.java.classLoader.getResourceAsStream(RESOURCE)?.use { it.readBytes() }
            ?: throw IOException("the orderer jar is missing from the plugin")
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hash = digest.joinToString("") { "%02x".format(it) }
        val target = directory.resolve("$NAME_PREFIX${hash.take(NAME_DIGITS)}.jar")
        if (Files.isRegularFile(target) && Files.size(target) == bytes.size.toLong() && Files.readAllBytes(target).contentEquals(bytes)) {
            return target
        }
        AtomicFile.write(target, bytes)
        return target
    }
}
