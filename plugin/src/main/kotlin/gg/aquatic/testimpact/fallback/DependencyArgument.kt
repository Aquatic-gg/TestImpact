package gg.aquatic.testimpact.fallback

/**
 * Recognises the one use of `project(..)` in a module script that configures nothing of the other project: the direct
 * argument of a dependency declaration in a `dependencies { }` block, optionally wrapped in `platform`,
 * `enforcedPlatform` or `testFixtures`, as one whole statement. An allowlist: every other form, also one this does not
 * know, counts as an access to the other project. Pure text, no Gradle model.
 */
internal object DependencyArgument {

    private val WRAPPERS = setOf("platform", "enforcedPlatform", "testFixtures")
    private val CONFIGURATION = Regex(
        "(?:implementation|api|compileOnly|compileOnlyApi|runtimeOnly|annotationProcessor|kapt|ksp|compile|runtime)" +
            "|[a-z]\\w*(?:Implementation|Api|CompileOnly|CompileOnlyApi|RuntimeOnly|AnnotationProcessor|Kapt|Ksp|Compile|Runtime)",
    )
    private val STRING_NAME = Regex("\\w+")
    private const val BLOCK = "dependencies"
    private const val CONFIGURE_PREFIX = "configure"

    /**
     * Characters that continue an expression on the next line, so the statement does not end there; a `{` is the
     * trailing block of the call.
     */
    private const val CONTINUATIONS = ".?!:=+-*&|{"

    /**
     * @param start index of `project` in [text].
     * @param argumentsFrom index right after the `(` of that call.
     */
    fun isPlain(text: String, start: Int, argumentsFrom: Int): Boolean =
        afterClosing(text, argumentsFrom)?.let { isPlainValue(text, start, it) } ?: false

    /**
     * The same for any value that stands for a project, such as a typesafe accessor `projects.core` or `rootProject`.
     *
     * @param start index of the first character of the value in [text].
     * @param end index right after its last character.
     */
    fun isPlainValue(text: String, start: Int, end: Int): Boolean {
        var callStart = start
        var closers = 0
        var wrapped = false
        while (true) {
            val before = skipBack(text, callStart - 1)
            if (before < 0) return false
            val paren = text[before] == '('
            if (!paren && !isIdentifier(text[before])) return false
            val name = nameEndingAt(text, if (paren) skipBack(text, before - 1) else before) ?: return false
            if (name.literal && !paren) return false
            if (paren) closers++
            if (!name.literal && !wrapped && name.text in WRAPPERS) {
                wrapped = true
                callStart = name.start
                continue
            }
            if (!name.literal && !isConfiguration(text, name.text)) return false
            return startsStatement(text, name.start) && endsStatement(text, end, closers) && inDependencies(text, name.start)
        }
    }

    private class Name(val start: Int, val text: String, val literal: Boolean)

    /** A configuration name that the script itself does not define as a function or a value of its own. */
    private fun isConfiguration(text: String, name: String): Boolean =
        CONFIGURATION.matches(name) && !name.startsWith(CONFIGURE_PREFIX) &&
            !Regex("""\b(?:fun|def|val|var)\s+(?:[\w.<>?]+\.)?${Regex.escape(name)}\b""").containsMatchIn(text)

    private fun nameEndingAt(text: String, end: Int): Name? {
        if (end < 0) return null
        if (text[end] == '"') {
            val open = text.lastIndexOf('"', end - 1)
            if (open < 0) return null
            val inner = text.substring(open + 1, end)
            return if (STRING_NAME.matches(inner)) Name(open, inner, literal = true) else null
        }
        var from = end
        while (from >= 0 && isIdentifier(text[from])) from--
        return if (from == end) null else Name(from + 1, text.substring(from + 1, end + 1), literal = false)
    }

    /** Index right after the `)` that closes the call whose arguments start at [from], null when it never closes. */
    private fun afterClosing(text: String, from: Int): Int? {
        var depth = 1
        var at = from
        while (at < text.length) {
            when (text[at]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return at + 1
            }
            at++
        }
        return null
    }

    /** Only spaces or tabs between the start of the line, a `{` or a `;` and [at]. */
    private fun startsStatement(text: String, at: Int): Boolean {
        var before = at - 1
        while (before >= 0 && (text[before] == ' ' || text[before] == '\t')) before--
        return before < 0 || text[before] in "\n\r{;"
    }

    /** After the call at [from]: exactly [closers] closing parentheses, then the end of the statement. */
    private fun endsStatement(text: String, from: Int, closers: Int): Boolean {
        var at = from
        repeat(closers) {
            while (at < text.length && text[at].isWhitespace()) at++
            if (at >= text.length || text[at] != ')') return false
            at++
        }
        while (at < text.length && (text[at] == ' ' || text[at] == '\t')) at++
        if (at >= text.length || text[at] in ";}") return true
        if (text[at] != '\n' && text[at] != '\r' && !text.startsWith("//", at)) return false
        at = afterComments(text, at) ?: return false
        return at >= text.length || text[at] !in CONTINUATIONS
    }

    /**
     * The first character after the whitespace and the comments from [from] on: a comment between a call and a
     * member access on the next line does not end the statement. Null when a block comment never closes.
     */
    private fun afterComments(text: String, from: Int): Int? {
        var at = from
        while (at < text.length) {
            at = when {
                text[at].isWhitespace() -> at + 1
                text.startsWith("//", at) -> text.indexOf('\n', at).let { if (it < 0) text.length else it }
                text.startsWith("/*", at) -> text.indexOf("*/", at + 2).let { if (it < 0) return null else it + 2 }
                else -> return at
            }
        }
        return at
    }

    /** Whether the innermost block around [at] is a `dependencies { }` block. */
    private fun inDependencies(text: String, at: Int): Boolean {
        var depth = 0
        var index = at - 1
        while (index >= 0) {
            when (text[index]) {
                '}' -> depth++
                '{' -> if (depth == 0) break else depth--
            }
            index--
        }
        if (index < 0) return false
        return nameEndingAt(text, skipBack(text, index - 1))?.let { !it.literal && it.text == BLOCK } ?: false
    }

    private fun skipBack(text: String, from: Int): Int {
        var at = from
        while (at >= 0 && text[at].isWhitespace()) at--
        return at
    }

    private fun isIdentifier(char: Char): Boolean = char.isLetterOrDigit() || char == '_'
}
