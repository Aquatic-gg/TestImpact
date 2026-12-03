package gg.aquatic.testimpact.recall

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * The key-input edits of the result-cache mode: before priming, one production file per edit gets a property that changes what
 * the cache sees of its class, never what the class does. The classes that test it must then be reused on the unmutated tree,
 * and the mutants of that file must still move their keys.
 */
internal enum class KeyInputEdit(val label: String) {
    /** The constants file reads the clock; its users reach it only by constant, so they stay reusable. See [ClockedConstant]. */
    CONSTANT("clocked constant"),

    /** A class that reads `System.nanoTime`, a duration the cache ignores outside the test roots. See [ClassProperty]. */
    DURATION("duration-only class"),

    /** A class that reads the clock and is named in `resultCacheTrust`, which lifts the refusal. See [ClassProperty]. */
    TRUSTED("trusted clock-reading class"),
    ;

    /** The 1-based line of [text] after which [edit] inserts, null when the file cannot take this edit. */
    fun insertionLine(text: String): Int? = when (this) {
        CONSTANT -> ClockedConstant.insertionLine(text)
        DURATION, TRUSTED -> ClassProperty.insertionLine(text)
    }

    /** [insertionLine] of the file at [file], null when it cannot take this edit or cannot be read. */
    fun insertionLine(file: Path): Int? = read(file)?.let(::insertionLine)

    /** The bytes of [original] with the edit, null when the file cannot take it. */
    fun edit(original: ByteArray): ByteArray? = when (this) {
        CONSTANT -> ClockedConstant.withClock(original)
        DURATION -> ClassProperty.withProperty(original, ClassProperty.DURATION)
        TRUSTED -> ClassProperty.withProperty(original, ClassProperty.CLOCK)
    }

    /** The `resultCacheTrust` entry the builds pass for the file at [file], null when this edit needs none. */
    fun trust(file: Path): String? = if (this == TRUSTED) className(file) else null

    companion object {
        /** The class [ClassProperty] would edit in the file at [file], null when it would edit none or the file cannot be read. */
        fun className(file: Path): String? = read(file)?.let(ClassProperty::className)

        private fun read(file: Path): String? = try {
            String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)
        } catch (_: IOException) {
            null
        }
    }
}
