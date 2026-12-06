package gg.aquatic.testimpact.fallback

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Judges whether a change of one module build script only adds, removes or edits dependency coordinates, so that
 * what the change can still affect is observable from the resolved model rather than from the script text.
 *
 * The text is read line by line without backtracking and only ever errs toward [Verdict.OTHER]: a changed line that is
 * not a single-line dependency declaration directly inside a top-level `dependencies {` block, a comment or a blank
 * line, a script that cannot be read as UTF-8 within [MAX_BYTES], and any script that [veto] flags are all `OTHER`.
 */
internal object DependencyDiff {

    /** Larger scripts are never judged. */
    const val MAX_BYTES: Int = 8 * 1024 * 1024

    enum class Verdict { COORDINATES, OTHER }

    /** @property reason why the verdict is [Verdict.OTHER], or what made the change coordinate-only. */
    data class Judgement(val verdict: Verdict, val reason: String)

    /** One hunk of `git diff -U0`: the changed line ranges, 1-based, of the base and the HEAD side. */
    data class Hunk(val oldStart: Int, val oldCount: Int, val newStart: Int, val newCount: Int)

    /**
     * @param base text of the script at the base, null when it is absent or unreadable
     * @param head text of the script at HEAD, null when it is absent or unreadable
     * @param hunks the hunks of `git diff -U0` between them, null when they could not be parsed
     * @param groovy whether the script is `build.gradle` (dependency declarations may omit the parentheses)
     */
    fun judge(base: ByteArray?, head: ByteArray?, hunks: List<Hunk>?, groovy: Boolean): Judgement {
        if (base == null || head == null) return other("a side of the script is absent or unreadable")
        if (hunks.isNullOrEmpty()) return other("no changed line is known")
        val baseText = decode(base) ?: return other("the base is not UTF-8 or larger than $MAX_BYTES bytes")
        val headText = decode(head) ?: return other("HEAD is not UTF-8 or larger than $MAX_BYTES bytes")
        veto(baseText)?.let { return other("the base contains $it") }
        veto(headText)?.let { return other("HEAD contains $it") }
        val baseKinds = scan(baseText, groovy) ?: return other("the base cannot be read line by line")
        val headKinds = scan(headText, groovy) ?: return other("HEAD cannot be read line by line")
        for (hunk in hunks) {
            changedLine(baseKinds, hunk.oldStart, hunk.oldCount, "the base")?.let { return other(it) }
            changedLine(headKinds, hunk.newStart, hunk.newCount, "HEAD")?.let { return other(it) }
        }
        return Judgement(Verdict.COORDINATES, "only dependency coordinates, comments and blank lines changed")
    }

    /** The hunks of a `git diff -U0` text, or null when a hunk header is not one. Lines that are no header are skipped. */
    fun parseHunks(diff: String): List<Hunk>? {
        val hunks = ArrayList<Hunk>()
        for (line in diff.lineSequence()) {
            if (!line.startsWith("@@")) continue
            hunks += parseHunk(line) ?: return null
        }
        return hunks
    }

    /**
     * The first token of [text] that lets the script reach beyond its own dependency declarations, or null. A script
     * that has one is never narrowed, whatever lines changed, since the text can then act on other projects or
     * keep state across builds.
     */
    fun veto(text: String): String? {
        for (line in text.lineSequence()) {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("//") || trimmed.startsWith("import ") || trimmed.startsWith("package ")) continue
            for ((token, matches) in VETOES) if (matches(line)) return token
        }
        return null
    }

    private fun other(reason: String) = Judgement(Verdict.OTHER, reason)

    private fun decode(bytes: ByteArray): String? {
        if (bytes.size > MAX_BYTES) return null
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun parseHunk(header: String): Hunk? {
        val close = header.indexOf(" @@", 3)
        if (!header.startsWith("@@ -") || close < 0) return null
        val ranges = header.substring(3, close).split(' ')
        if (ranges.size != 2 || !ranges[0].startsWith("-") || !ranges[1].startsWith("+")) return null
        val old = range(ranges[0].substring(1)) ?: return null
        val new = range(ranges[1].substring(1)) ?: return null
        return Hunk(old.first, old.second, new.first, new.second)
    }

    private fun range(text: String): Pair<Int, Int>? {
        val parts = text.split(',')
        if (parts.size > 2) return null
        val start = parts[0].toIntOrNull() ?: return null
        val count = if (parts.size == 2) parts[1].toIntOrNull() ?: return null else 1
        return if (start < 0 || count < 0) null else start to count
    }

    private fun changedLine(kinds: Array<LineKind>, start: Int, count: Int, side: String): String? {
        if (count == 0) return null
        if (start < 1 || start.toLong() + count - 1 > kinds.size) return "a changed line lies outside $side"
        for (line in start until start + count) {
            if (kinds[line - 1] == LineKind.OTHER) return "line $line of $side is not a dependency declaration, comment or blank line"
        }
        return null
    }

    /** The kind of every line, or null when the structure of the script cannot be followed. */
    private fun scan(text: String, groovy: Boolean): Array<LineKind>? {
        val lines = text.split('\n')
        val kinds = Array(lines.size) { LineKind.OTHER }
        val dependency = if (groovy) GROOVY_DEPENDENCY else KOTLIN_DEPENDENCY
        var depth = 0
        var inComment = false
        var inDependencies = false
        for ((index, raw) in lines.withIndex()) {
            val line = raw.trimEnd('\r')
            if (line.contains("\"\"\"") || line.contains("'''")) return null
            val startDepth = depth
            val startsInComment = inComment
            val code = StringBuilder()
            inComment = strip(line, inComment, code)
            for (char in code) {
                if (char == '{') depth++ else if (char == '}') depth--
                if (depth < 0) return null
            }
            kinds[index] = when {
                line.isBlank() -> LineKind.COMMENT_OR_BLANK
                code.isBlank() && startsInComment == inComment -> LineKind.COMMENT_OR_BLANK
                !startsInComment && !inComment && startDepth == 1 && inDependencies && isDeclaration(dependency, line) -> LineKind.DEPENDENCY
                else -> LineKind.OTHER
            }
            if (startDepth == 0) inDependencies = depth == 1 && DEPENDENCIES_HEADER.matches(code.trim())
            if (depth == 0) inDependencies = false
        }
        return if (depth == 0 && !inComment) kinds else null
    }

    /** Appends the code of [line] without comments and with every string reduced to `""`; returns whether a block comment stays open. */
    private fun strip(line: String, startsInComment: Boolean, code: StringBuilder): Boolean {
        var inComment = startsInComment
        var at = 0
        while (at < line.length) {
            if (inComment) {
                val end = line.indexOf("*/", at)
                if (end < 0) return true
                inComment = false
                at = end + 2
                continue
            }
            val char = line[at]
            val next = if (at + 1 < line.length) line[at + 1] else ' '
            when {
                char == '/' && next == '/' -> return false
                char == '/' && next == '*' -> { inComment = true; at += 2 }
                char == '"' || char == '\'' -> {
                    at = endOfString(line, at)
                    code.append("\"\"")
                }
                else -> { code.append(char); at++ }
            }
        }
        return inComment
    }

    /** The index after the string that opens at [open], or the end of the line when it is not closed. */
    private fun endOfString(line: String, open: Int): Int {
        val quote = line[open]
        var at = open + 1
        while (at < line.length) {
            when (line[at]) {
                '\\' -> at++
                quote -> return at + 1
            }
            at++
        }
        return line.length
    }

    private enum class LineKind { COMMENT_OR_BLANK, DEPENDENCY, OTHER }

    private const val CONFIGURATION = "[A-Za-z][A-Za-z0-9]*"
    private const val ACCESSOR = "(?:\\.[A-Za-z][\\w-]*)+"

    /** A string whose only templates are `$name` and `${name.name}`: a template may not call code at configuration. */
    private const val KOTLIN_STRING = "\"(?:[^\"\\\\$]++|\\$[A-Za-z_]\\w*+|\\$\\{[A-Za-z_]\\w*+(?:\\.[A-Za-z_]\\w*+)*\\})*+\""
    private const val GROOVY_STRING = "(?:$KOTLIN_STRING|'[^'\\\\]*')"

    /** The regex engine recurses once per repeated group, so a longer line is never read as a declaration. */
    private const val MAX_DECLARATION_CHARS = 400

    private fun isDeclaration(regex: Regex, line: String) = line.length <= MAX_DECLARATION_CHARS && regex.matches(line)

    private fun operand(string: String): String {
        val argument = "(?:$string|libs$ACCESSOR|projects$ACCESSOR|project\\($string\\))"
        return "(?:$argument|(?:platform|enforcedPlatform|testFixtures)\\($argument\\))"
    }

    private val KOTLIN_DEPENDENCY = Regex("\\s*$CONFIGURATION\\(${operand(KOTLIN_STRING)}\\)\\s*(?://.*)?")

    private val GROOVY_DEPENDENCY = Regex(
        "\\s*$CONFIGURATION(?:\\(${operand(GROOVY_STRING)}\\)|\\s+${operand(GROOVY_STRING)})\\s*(?://.*)?",
    )

    private val DEPENDENCIES_HEADER = Regex("dependencies\\s*\\{")

    private fun literal(token: String): Pair<String, (String) -> Boolean> = token to { line -> token in line }

    private fun pattern(token: String, regex: String): Pair<String, (String) -> Boolean> {
        val compiled = Regex(regex)
        return token to { line -> compiled.containsMatchIn(line) }
    }

    /**
     * A `project(path)` or Groovy's `project 'path'` that is not an operand of a dependency declaration reads or
     * configures another project (`def other = project ':x'`). The argument-less `project()` of a test suite dependency
     * names the project itself. The quote form must open a path (`:x`, `x`) and may follow a `.` (`it.project ':b'`),
     * but not a word or `-`, and a quote that closes a coordinate (`'g:project', 'h:i:1'`) opens no path.
     */
    private val PROJECT_CALL = Regex("\\bproject\\s*\\((?!\\s*\\))|(?<![\\w-])project\\s*(['\"])[:\\w][^'\"]*\\1")

    /**
     * A line that opens with `project(path)` (or Groovy's `project 'path'`) reads as a declaration whose configuration
     * is `project`, but no configuration has that name: it is a call whose result a next `.tasks...` line configures,
     * or the operand line of a declaration split over lines, which cannot be told apart line by line.
     */
    private val LEADING_PROJECT_CALL = Regex("^\\s*project\\s*(?:\\((?!\\s*\\))|['\"])")

    private fun isProjectCall(line: String): Boolean = when {
        LEADING_PROJECT_CALL.containsMatchIn(line) -> true
        !PROJECT_CALL.containsMatchIn(line) -> false
        else -> !isDeclaration(KOTLIN_DEPENDENCY, line) && !isDeclaration(GROOVY_DEPENDENCY, line)
    }

    private val VETOES: List<Pair<String, (String) -> Boolean>> = listOf(
        literal("System.setProperty"),
        literal("sharedServices"),
        pattern("gradle.", "\\bgradle\\s*\\."),
        literal("getGradle"),
        literal("rootProject"),
        literal("allprojects"),
        literal("subprojects"),
        literal("*."),
        pattern("parent", "\\bparent\\b"),
        pattern("object", "\\bobject\\s"),
        literal("enum class"),
        literal("@Singleton"),
        pattern("ext/extra", "(?<![\\w:-])(?:ext|extra)\\s*[.\\[{=(]"),
        pattern(".dependencies", "\\.dependencies\\b"),
        literal("allDependencies"),
        literal("findProject"),
        literal("evaluationDependsOn"),
        pattern("configure(", "\\bconfigure\\s*\\("),
        literal("getByPath"),
        literal("findByPath"),
        "project(" to ::isProjectCall,
    )
}
