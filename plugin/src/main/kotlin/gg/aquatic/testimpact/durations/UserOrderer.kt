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

    /**
     * A short description of why the order is left alone: where the orderer is set, or that the search could not be
     * finished (too many entries, a file too large or of unknown size), since a user's own orderer must never be
     * overridden. Null when nothing sets one.
     */
    fun find(systemProperties: Map<String, Any?>, jvmArgs: List<String>, classpath: Iterable<File>): String? {
        if (PROPERTY in systemProperties) return "the task sets the system property '$PROPERTY'"
        if (jvmArgs.any { it.startsWith("-D$PROPERTY=") }) return "the task passes '$PROPERTY' as a JVM argument"
        var seen = 0
        var unsure: File? = null
        for (entry in classpath) {
            if (seen++ >= MAX_ENTRIES) return "the test classpath has more than $MAX_ENTRIES entries, so it is not searched for '$PROPERTY'"
            when (verdict(entry)) {
                Verdict.SETS -> return "'$PLATFORM_PROPERTIES' in ${entry.name} sets '$PROPERTY'"
                Verdict.UNKNOWN -> if (unsure == null) unsure = entry
                Verdict.NONE -> Unit
            }
        }
        return unsure?.let { "'$PLATFORM_PROPERTIES' in ${it.name} is too large or of unknown size, so it is not searched for '$PROPERTY'" }
    }

    private enum class Verdict { SETS, NONE, UNKNOWN }

    private fun verdict(entry: File): Verdict = try {
        val text = when {
            entry.isDirectory -> directoryEntry(entry)
            entry.isFile && entry.extension == "jar" -> jarEntry(entry)
            else -> Content.Absent
        }
        when (text) {
            Content.Absent -> Verdict.NONE
            Content.Unsure -> Verdict.UNKNOWN
            is Content.Bytes -> if (Properties().apply { load(text.value.inputStream()) }.containsKey(PROPERTY)) Verdict.SETS else Verdict.NONE
        }
    } catch (_: IOException) {
        Verdict.NONE
    } catch (_: IllegalArgumentException) {
        Verdict.NONE
    }

    private sealed interface Content {
        data object Absent : Content
        data object Unsure : Content
        class Bytes(val value: ByteArray) : Content
    }

    private fun directoryEntry(directory: File): Content {
        val file = directory.resolve(PLATFORM_PROPERTIES)
        if (!file.isFile) return Content.Absent
        return if (file.length() in 0..MAX_PROPERTIES_BYTES) Content.Bytes(file.readBytes()) else Content.Unsure
    }

    private fun jarEntry(jar: File): Content = ZipFile(jar).use { zip ->
        val entry = zip.getEntry(PLATFORM_PROPERTIES) ?: return@use Content.Absent
        if (entry.size !in 0..MAX_PROPERTIES_BYTES) return@use Content.Unsure
        Content.Bytes(zip.getInputStream(entry).use { stream -> stream.readBytes() })
    }
}
