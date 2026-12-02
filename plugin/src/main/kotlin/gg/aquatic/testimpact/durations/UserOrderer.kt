package gg.aquatic.testimpact.durations

import java.io.File
import java.io.IOException
import java.util.Properties
import java.util.zip.ZipFile

/** Finds out whether the build already chose a Jupiter class orderer, which the plugin then leaves alone. */
internal object UserOrderer {
    const val PROPERTY = "junit.jupiter.testclass.order.default"

    private const val PLATFORM_PROPERTIES = "junit-platform.properties"
    private const val MAX_ENTRIES = 1_000
    private const val MAX_PROPERTIES_BYTES = 64 * 1024

    /** A short description of where the orderer is set, or null when nothing sets one. */
    fun find(systemProperties: Map<String, Any?>, jvmArgs: List<String>, classpath: Iterable<File>): String? {
        if (PROPERTY in systemProperties) return "the task sets the system property '$PROPERTY'"
        if (jvmArgs.any { it.startsWith("-D$PROPERTY=") }) return "the task passes '$PROPERTY' as a JVM argument"
        val source = classpath.asSequence().take(MAX_ENTRIES).firstOrNull { setsOrderer(it) }
        return source?.let { "'$PLATFORM_PROPERTIES' in ${it.name} sets '$PROPERTY'" }
    }

    private fun setsOrderer(entry: File): Boolean = try {
        val text = when {
            entry.isDirectory -> entry.resolve(PLATFORM_PROPERTIES).takeIf { it.isFile && it.length() <= MAX_PROPERTIES_BYTES }?.readBytes()
            entry.isFile && entry.extension == "jar" -> jarEntry(entry)
            else -> null
        }
        text != null && Properties().apply { load(text.inputStream()) }.containsKey(PROPERTY)
    } catch (_: IOException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun jarEntry(jar: File): ByteArray? = ZipFile(jar).use { zip ->
        val entry = zip.getEntry(PLATFORM_PROPERTIES)?.takeIf { it.size in 0..MAX_PROPERTIES_BYTES }
        entry?.let { zip.getInputStream(it).use { stream -> stream.readBytes() } }
    }
}
