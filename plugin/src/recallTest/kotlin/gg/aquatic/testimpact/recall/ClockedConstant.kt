package gg.aquatic.testimpact.recall

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * The key-input edit of the result-cache mode. The class that holds the last `const val` of a Kotlin file gets a property that
 * reads the clock, so the result cache counts it as nondeterministic while the constant keeps its value. The users of the
 * constant have it folded into their own bytes and never run that class, so the cache has to keep them reusable and, when a mutant
 * changes the value, move their key: a user that keeps its key would be left out although its test fails.
 *
 * The line goes in after the last constant of the file, so no constant line moves and the mutants of the constants still land
 * where they were planned; [insertionLine] tells which lines of the file shift. [withClock] changes the file's text, never its
 * constants.
 */
internal object ClockedConstant {
    const val PROPERTY = "recallClock"

    private const val DECLARATION = "val $PROPERTY: Long = System.currentTimeMillis()"
    private val CONSTANT = Regex(
        """(?m)^([ \t]*)(?:(?:public|internal|private|protected)[ \t]+)?const[ \t]+val[ \t]+\w+[ \t]*(?::[ \t]*\w+[ \t]*)?=[ \t]*""" +
            """(?:"[^"\\\r\n]*"|-?\d+[lL]?|true|false)(?=[ \t]*\r?$)""",
    )

    /** The 1-based line after which [apply] inserts, null when [text] has no constant on a line of its own. */
    fun insertionLine(text: String): Int? {
        val last = CONSTANT.findAll(text).lastOrNull() ?: return null
        return text.substring(0, last.range.first).count { it == '\n' } + 1
    }

    /** [insertionLine] of the file at [file], null when it holds no such constant or cannot be read. */
    fun insertionLine(file: Path): Int? = read(file)?.let(::insertionLine)

    /** [text] with the clock property after its last constant, null when it has none. A text not ending in a newline gets one before it. */
    fun withClock(text: String): String? {
        val last = CONSTANT.findAll(text).lastOrNull() ?: return null
        val indent = last.groupValues[1]
        val newline = text.indexOf('\n', last.range.last)
        val ending = if ("\r\n" in text) "\r\n" else "\n"
        if (newline < 0) return text + ending + indent + DECLARATION
        return text.substring(0, newline + 1) + indent + DECLARATION + ending + text.substring(newline + 1)
    }

    /** The bytes of [original] with the property, or null when the file has no constant to put it after. */
    fun withClock(original: ByteArray): ByteArray? =
        withClock(String(original, StandardCharsets.ISO_8859_1))?.toByteArray(StandardCharsets.ISO_8859_1)

    private fun read(file: Path): String? = try {
        String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)
    } catch (_: IOException) {
        null
    }
}
