package gg.aquatic.testimpact.recall

import java.nio.charset.StandardCharsets

/**
 * A property added at the end of the one top-level class or object of a Kotlin file, before the brace that closes it, so no
 * line of the class moves and the mutants above it still land where they were planned. A file qualifies only when its single
 * top-level declaration is a plain class or object with a body, and it reads no clock, no resource and uses no reflection:
 * the result cache refuses those for reasons of their own, which would hide what the property is there to show.
 */
internal object ClassProperty {
    /** A duration read, which the result cache ignores outside the test roots. */
    const val DURATION = "val recallNanos: Long = System.nanoTime()"

    /** A clock read, which the result cache refuses unless the class is trusted. */
    const val CLOCK = "val recallTrusted: Long = System.currentTimeMillis()"

    private const val INDENT = "    "
    private val DECLARATION = Regex("""^(?:(?:public|internal|open|final|data)[ \t]+)*(?:class|object)[ \t]+(\w+)[^{]*\{[ \t]*$""")
    private val CLOSING = Regex("""(?m)^\}[ \t]*\r?$""")
    private val PACKAGE = Regex("""(?m)^package[ \t]+([\w.]+)""")
    private val NOT_DECLARATIONS = listOf("package", "import", "//", "/*", "@", "}", ")")
    private val UNSUITABLE = listOf(
        "::class", ".javaClass", "Class.forName", "ServiceLoader", "getResource", "System.", "Random", "Instant", "Clock",
    )

    private class Target(val name: String, val closing: Int)

    /** The 1-based line after which [withProperty] inserts, null when [text] does not qualify. */
    fun insertionLine(text: String): Int? = target(text)?.let { target -> text.substring(0, target.closing).count { it == '\n' } }

    /** [text] with [declaration] as the last member of its class, null when it does not qualify. */
    fun withProperty(text: String, declaration: String): String? {
        val target = target(text) ?: return null
        val ending = if ("\r\n" in text) "\r\n" else "\n"
        return text.substring(0, target.closing) + INDENT + declaration + ending + text.substring(target.closing)
    }

    /** The bytes of [original] with [declaration], or null when the file does not qualify. */
    fun withProperty(original: ByteArray, declaration: String): ByteArray? =
        withProperty(String(original, StandardCharsets.ISO_8859_1), declaration)?.toByteArray(StandardCharsets.ISO_8859_1)

    /** The binary name of the class [withProperty] edits, as a `resultCacheTrust` entry names it; null when [text] does not qualify. */
    fun className(text: String): String? {
        val target = target(text) ?: return null
        val packageName = PACKAGE.find(text)?.groupValues?.get(1) ?: return target.name
        return "$packageName.${target.name}"
    }

    private fun target(text: String): Target? {
        if (UNSUITABLE.any { it in text }) return null
        val declaration = text.lines()
            .filter { line -> line.isNotBlank() && !line[0].isWhitespace() && NOT_DECLARATIONS.none { line.startsWith(it) } }
            .singleOrNull() ?: return null
        val name = DECLARATION.find(declaration)?.groupValues?.get(1) ?: return null
        val closing = CLOSING.findAll(text).lastOrNull() ?: return null
        if (text.substring(closing.range.last + 1).isNotBlank()) return null
        return Target(name, closing.range.first)
    }
}
