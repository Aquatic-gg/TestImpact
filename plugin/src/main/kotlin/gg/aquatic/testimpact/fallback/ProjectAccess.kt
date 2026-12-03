package gg.aquatic.testimpact.fallback

/**
 * Whether the text of a build script, or of a build-logic source, may get hold of another project of the build, of
 * its tasks or of the build itself. Every name that hands one out counts, in any form (a call, a property, a Groovy
 * spread `allprojects*.version`, a safe call, a method reference), except the few shapes listed here, which are an
 * allowlist: a form this does not know counts as an access.
 *
 * - `project(..)`, a typesafe accessor `projects.x` or `rootProject` as a plain dependency argument, see
 *   [DependencyArgument];
 * - an unqualified configuration block `allprojects { }` or `subprojects { }`: it configures the projects it walks
 *   and hands nothing back by itself;
 * - `rootProject` or `parent` followed by a member that only reads where the project lies or what it is called
 *   ([INERT_MEMBERS]), in a text that runs for one project only;
 * - the word `gradle` as part of a package, a file name or a coordinate, and the `Gradle` object read for the
 *   invocation only (`gradle.startParameter`, `gradle.gradleVersion`).
 *
 * A line that is a `//` comment and the lines of a block comment in the usual shape are not read; a comment that
 * shares its line with code is. Pure text, no Gradle model.
 */
internal object ProjectAccess {

    /**
     * Names that hand out another project, its tasks or the internals of the build, whatever follows them; and state
     * every project of the build shares: the system properties of the build JVM (also through a static import of
     * `System`) and the build services one project registers and another one obtains by name.
     */
    private val GATEWAYS = Regex(
        """\b(?:findProject|evaluationDependsOn\w*|childProjects|getChildProjects|getAllprojects|getSubprojects""" +
            """|getByPath|findByPath|getAllTasks|getTasksByName|dependencyProject|getDependencyProject""" +
            """|ProjectInternal|GradleInternal|ProjectRegistry|ProjectStateRegistry""" +
            """|BuildServiceRegistry|registerIfAbsent|sharedServices|getSharedServices""" +
            """|System\s*(?:\.&|::|\.)\s*(?:\*|properties|getProperties|setProperty|setProperties|clearProperty))(?!\w)""",
    )
    private val WALKS = Regex("""\b(?:allprojects|subprojects)(?!\w)""")
    private val OUTWARD = Regex("""\b(rootProject|getRootProject|parent|getParent)(?!\w)(?:\s*\(\s*\))?""")
    private val INERT_MEMBERS = Regex(
        """\s*(?:\?|!!)?\s*\.\s*(?:name|version|group|path|projectDir|rootDir|buildDir|description|displayName|buildFile""" +
            """|depth|layout|providers|libs|file|files|fileTree|property|findProperty|hasProperty|properties|getName|getVersion""" +
            """|getGroup|getPath|getProjectDir|getRootDir|getBuildDir|getDescription|getDisplayName|getBuildFile|getDepth""" +
            """|getLayout|getProviders)(?!\w)(?!\s*[-+*/%]?=(?!=))""",
    )
    private const val ROOT = "rootProject"

    private val PROJECT_CALL = Regex("""\bproject\s*\(""")

    /** The Groovy call without parentheses, `project ':x', { }`, only outside a string literal. */
    private val PROJECT_QUOTED = Regex("""\bproject\s*['"]""")

    /** A reference to the method itself, `::project` or Groovy `this.&project`, called later under another name. */
    private val PROJECT_REFERENCE = Regex("""(?:::|\.&)\s*project(?!\w)(?!\s*\()""")

    /** A typesafe project accessor, `projects.core.api`: it reads the other project's version and group on request. */
    private val ACCESSOR = Regex("""\bprojects\s*\.\s*\w+(?:\s*\.\s*\w+)*""")

    private val GRADLE = Regex("""\b(gradle|getGradle)(?!\w)""")
    private val GRADLE_INERT = Regex(
        """\s*(?:\?|!!)?\s*\.\s*(?:startParameter|gradleVersion|gradleUserHomeDir|gradleHomeDir|getStartParameter""" +
            """|getGradleVersion|getGradleUserHomeDir|getGradleHomeDir)(?!\w)""",
    )
    private val GETTER_CALL = Regex("""\s*\(\s*\)""")
    private val FILE_TAIL = Regex("""(?:\.kts|\.properties)?['"]|\.kts(?!\w)|\.org(?!\w)""")
    private val PACKAGE_ROOTS = setOf("org", "com", "io", "net", "dev")
    private val DECLARATIONS = listOf("import ", "package ")
    private const val BUILD_FILE = "build"
    private const val TRIPLE_DOUBLE = "\"\"\""
    private const val TRIPLE_SINGLE = "'''"

    /**
     * @param shared whether [text] may run for a project other than the one that owns it: a convention plugin, a
     * script applied with `apply(from = ..)`, a changed module script. There every use of `rootProject` or `parent`
     * beyond the inert members counts, as it may hand the state of the project it runs for to another one. In the
     * script of one project such a use counts only next to a block that walks other projects.
     */
    fun reaches(text: String, shared: Boolean): Boolean {
        val code = withoutComments(text)
        if (GATEWAYS.containsMatchIn(code) || namesProject(code) || usesGradle(code)) return true
        var walks = false
        for (walk in WALKS.findAll(code)) {
            if (!isBlock(code, walk.range)) return true
            walks = true
        }
        return (shared || walks) && OUTWARD.findAll(code).any { !isInert(code, it) }
    }

    /** Whether a settings script holds the `Gradle` object, the place of its hooks that run for every project. */
    fun hooks(text: String): Boolean = usesGradle(withoutComments(text))

    private fun namesProject(code: String): Boolean =
        PROJECT_QUOTED.findAll(code).any { outsideString(code, it.range.first) } ||
            PROJECT_REFERENCE.containsMatchIn(code) ||
            PROJECT_CALL.findAll(code).any { !DependencyArgument.isPlain(code, it.range.first, it.range.last + 1) } ||
            ACCESSOR.findAll(code).any { !DependencyArgument.isPlainValue(code, it.range.first, it.range.last + 1) }

    /** An unqualified `allprojects {` or `subprojects {`: nothing before the name hands it out, a block follows. */
    private fun isBlock(code: String, range: IntRange): Boolean {
        var before = range.first - 1
        while (before >= 0 && code[before].isWhitespace()) before--
        if (before >= 0 && code[before] in ".:&") return false
        var after = range.last + 1
        while (after < code.length && code[after].isWhitespace()) after++
        return after < code.length && code[after] == '{'
    }

    private fun isInert(code: String, match: MatchResult): Boolean {
        val end = match.range.last + 1
        if (INERT_MEMBERS.matchesAt(code, end)) return true
        return match.value == ROOT && DependencyArgument.isPlainValue(code, match.range.first, end)
    }

    private fun usesGradle(code: String): Boolean = GRADLE.findAll(code).any { match ->
        val start = match.range.first
        val end = match.range.last + 1
        if (match.value != "gradle") {
            val call = GETTER_CALL.matchAt(code, end) ?: return@any true
            return@any !GRADLE_INERT.matchesAt(code, call.range.last + 1)
        }
        !(inDeclaration(code, start) || inName(code, start, end) || GRADLE_INERT.matchesAt(code, end))
    }

    /** An `import` or `package` line: the word is part of a package name. */
    private fun inDeclaration(code: String, at: Int): Boolean {
        val line = code.substring(code.lastIndexOf('\n', at - 1) + 1, at).trimStart()
        return DECLARATIONS.any(line::startsWith)
    }

    /** The word as a piece of a package, of a file name, of a path, of a host or of a coordinate. */
    private fun inName(code: String, start: Int, end: Int): Boolean {
        val before = code.getOrElse(start - 1) { ' ' }
        val after = code.getOrElse(end) { ' ' }
        // A slash that closes or opens a comment is no path separator.
        if (before == '-' || (before == '/' && code.getOrElse(start - 2) { ' ' } != '*')) return true
        if (after == '-' || (after == '/' && code.getOrElse(end + 1) { ' ' } !in "*/")) return true
        if (before == ':' && after in ":'\"") return true
        val tail = FILE_TAIL.matchAt(code, end)?.value
        if (tail != null && (before == '.' || tail.startsWith(".properties") || tail.startsWith(".org"))) return true
        if (before != '.') return false
        var from = start - 1
        while (from > 0 && (code[from - 1].isLetterOrDigit() || code[from - 1] in "_.")) from--
        val owner = code.substring(from, start - 1)
        return owner.substringAfterLast('.') == BUILD_FILE || owner.substringBefore('.') in PACKAGE_ROOTS
    }

    /** Whether [at] lies outside a string literal opened earlier on its line (`description = "A project"`). */
    private fun outsideString(text: String, at: Int): Boolean {
        var double = false
        var single = false
        var i = text.lastIndexOf('\n', at - 1) + 1
        while (i < at) {
            when (text[i]) {
                '\\' -> i++
                '"' -> if (!single) double = !double
                '\'' -> if (!double) single = !single
            }
            i++
        }
        return !double && !single
    }

    /**
     * [text] with its comment lines emptied: a line that starts with `//`, and a block comment that starts its line
     * with `/` and `*`, continues with lines starting with `*` and ends its last line. A line with a `$` or a triple
     * quote is kept, as it may be the live part of a multi-line string; so is every other comment.
     */
    fun withoutComments(text: String): String {
        val lines = text.split('\n')
        val kept = ArrayList<String>(lines.size)
        var at = 0
        while (at < lines.size) {
            val line = lines[at]
            val trimmed = line.trimStart()
            val last = when {
                trimmed.startsWith("//") && isDead(line) -> at
                trimmed.startsWith("/*") -> blockEnd(lines, at)
                else -> -1
            }
            if (last < 0) {
                kept += line
                at++
            } else {
                repeat(last - at + 1) { kept += "" }
                at = last + 1
            }
        }
        return kept.joinToString("\n")
    }

    private fun isDead(line: String): Boolean = '$' !in line && TRIPLE_DOUBLE !in line && TRIPLE_SINGLE !in line

    /** The last line of the block comment that starts at line [from], -1 when it has not the usual shape. */
    private fun blockEnd(lines: List<String>, from: Int): Int {
        for (at in from until lines.size) {
            val trimmed = lines[at].trim()
            if (!isDead(trimmed) || (at > from && !trimmed.startsWith("*"))) return -1
            val close = trimmed.indexOf("*/", if (at == from) 2 else 0)
            if (close >= 0) return if (close == trimmed.length - 2) at else -1
        }
        return -1
    }
}
