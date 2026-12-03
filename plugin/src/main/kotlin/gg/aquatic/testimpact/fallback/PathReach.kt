package gg.aquatic.testimpact.fallback

/**
 * Whether the text of a build script, or of a build-logic source, may read a file of another project by its path:
 * `file("../a/gradle.properties")` hands a module script to a project that names no other project. A path leaves the
 * project it is written for only through a handle that points outside it, so every such handle counts, in any form,
 * except the shapes listed here, which are an allowlist: a form this does not know counts.
 *
 * - Handles: the root or settings directory (`rootDir`, `settingsDir`, `layout.settingsDirectory`), the root project
 *   or the parent asked for a file or handed on as a whole (`rootProject.file(..)`, `rootProject.projectDir`,
 *   `parent.fileTree(..)`, `with(rootProject)`), a step up (`parentFile`, `.parent`, `resolveSibling`, a `..` in a
 *   string) and the working directory (`user.dir`).
 * - Let through: a handle with one constant path whose place is known (`rootProject.file("gradle/x.gradle.kts")`,
 *   `rootDir.resolve("config")`, `File(rootDir, "config")`, `"$rootDir/config"`, `file("../shared")`,
 *   `from("../LICENSE")`, `apply(from = "../x.gradle")`) and lies outside every other project: not in the directory
 *   of a project the text does not run for, and not above one. Also the output directory and the build file of the
 *   root project, a build a settings script includes, and the root handles in a text of the root itself.
 * - A string that ends in the name of a module script (`gradle.properties`, `build.gradle`, `build.gradle.kts`, a
 *   pattern with `gradle` in it) counts unless it is such a constant path to a script of the project the text runs
 *   for, of a project around it or of the root; the bare name counts wherever it is not handed to the own project.
 *
 * Pure text, no Gradle model.
 */
internal object PathReach {

    /**
     * @property own repo-relative directory of the project the text runs for, null when it may run for any.
     * @property root repo-relative root directory of the build the text belongs to.
     * @property modules repo-relative directories of the projects of the build other than its root.
     * @property atRoot whether the text belongs to the root of its build, whose own files the root handles name.
     * @property walks whether the text itself walks other projects: then the script of the project at hand is the
     * script of another project to the one that owns the text.
     */
    class Place(
        val own: String?,
        val root: String,
        val modules: List<String>,
        val atRoot: Boolean = own == root,
        val walks: Boolean = false,
    )

    private const val PATH = """(?<q>["'])(?<path>[^"'$\\\r\n]*)\k<q>"""
    private const val ROOT_DIRECTORY = """(?:rootProject\s*\.\s*(?:projectDir|rootDir)|rootDir|settingsDir)"""

    /** Nothing before the name hands it out, or the project itself does. */
    private const val OWN = """(?<![\w.$])(?:project\s*\.\s*)?"""
    private const val MEMBER = """\s*(?:\?|!!)?\s*\.\s*"""

    /**
     * The members of a project that hand out a place or a file, or run a block with the project as its receiver, in
     * which an unqualified `file(..)` is the file of that project.
     */
    private const val FILE_MEMBERS = "(?:projectDir|rootDir|file|files|fileTree|layout|buildDir|buildFile|uri|relativePath|relativeProjectPath" +
        "|zipTree|tarTree|resources|objects|copy|copySpec|sync|delete|mkdir|exec|javaexec|ant|isolated|buildscript|projectDirectory" +
        "|rootDirectory|afterEvaluate|beforeEvaluate|run|let|apply|also|with|tap|takeIf|takeUnless|getProjectDir|getRootDir|getLayout" +
        "|getBuildDir|getBuildFile|getResources|getObjects|getAnt|getIsolated|getBuildscript|getProjectDirectory|getRootDirectory)"

    private val ROOT_SHAPES = listOf(
        Regex("""(?<q>["'])\$\{?(?:rootProject\.(?:projectDir|rootDir)|rootDir|settingsDir)\}?/(?<path>[^"'$\\\r\n]*)\k<q>"""),
        Regex("""\brootProject\s*\.\s*(?:file|fileTree|uri|layout\s*\.\s*projectDirectory\s*\.\s*(?:file|dir))\s*\(\s*$PATH\s*\)"""),
        Regex("""\blayout\s*\.\s*settingsDirectory\s*\.\s*(?:file|dir)\s*\(\s*$PATH\s*\)"""),
        Regex("""\b$ROOT_DIRECTORY\s*\.\s*resolve\s*\(\s*$PATH\s*\)"""),
        Regex("""\bFile\s*\(\s*$ROOT_DIRECTORY\s*,\s*$PATH\s*\)"""),
    )
    private val OWN_SHAPES = listOf(
        Regex("""(?<q>["'])\$\{?(?:project\.)?projectDir\}?/(?<path>[^"'$\\\r\n]*)\k<q>"""),
        Regex("""$OWN(?:layout\s*\.\s*projectDirectory\s*\.\s*(?:file|dir)|file|files|fileTree|uri|from|into)\s*\(\s*$PATH\s*\)"""),
        Regex("""\bfrom\s*[=:]\s*$PATH"""),
        Regex("""${OWN}projectDir\s*\.\s*resolve\s*\(\s*$PATH\s*\)"""),
        Regex("""\bFile\s*\(\s*(?:project\s*\.\s*)?projectDir\s*,\s*$PATH\s*\)"""),
    )

    /** Placed by Gradle itself: nothing of a module lies there, and an included build is read as build logic. */
    private val PLACED = listOf(
        Regex("""\brootProject\s*\.\s*(?:layout\s*\.\s*buildDirectory|buildDir|buildFile)(?!\w)"""),
        Regex("""\bincludeBuild\s*\(?\s*$PATH"""),
    )

    private val ROOT_HANDLES = Regex(
        """\b(?:rootDir|getRootDir|settingsDir|getSettingsDir|settingsDirectory|getSettingsDirectory|rootDirectory|getRootDirectory""" +
            """|currentDir|getCurrentDir)(?!\w)""",
    )

    /** The root project asked for a file, or not asked for a member at all: kept, passed on, a receiver. */
    private val ROOT_PROJECT = Regex("""\b(?:rootProject|getRootProject\s*\(\s*\))(?!\w)(?:$MEMBER$FILE_MEMBERS(?!\w)|(?!$MEMBER\w))""")
    private val PARENT_PROJECT = Regex(
        """$OWN(?:parent|getParent\s*\(\s*\))(?!\w)(?:$MEMBER$FILE_MEMBERS(?!\w)|\s*(?:!!)?\s*(?:[)\r\n;]|$))""",
    )
    private val STEPS_UP = Regex("""\b(?:parentFile|getParentFile|resolveSibling)(?!\w)""")
    private val PARENT_MEMBER = Regex("""\.\s*(?:parent|getParent\s*\(\s*\))(?!\w)""")
    private val PROJECT_OWNERS = setOf("project", "this")
    private val LITERAL = Regex("""(["'])((?:\\.|(?!\1)[^\\\r\n])*)\1""")
    private val BLOCK_LITERAL = Regex("(\"\"\"|''')([\\s\\S]*?)\\1")
    private val SCRIPTS = setOf("gradle.properties", "build.gradle", "build.gradle.kts")
    private const val SCRIPT_WORD = "gradle"
    private const val WILDCARDS = "*?{["
    private const val UNKNOWN = "$WILDCARDS$"
    private const val WORKING_DIRECTORY = "user.dir"
    private const val ROOT_NAME = "rootProject"
    private const val UP = ".."

    fun leaves(text: String, place: Place): Boolean {
        val code = StringBuilder(ProjectAccess.withoutComments(text))
        if (consume(code, ROOT_SHAPES) { placedLeaves(it, fromRoot = true, place) }) return true
        if (consume(code, OWN_SHAPES) { placedLeaves(it, fromRoot = false, place) }) return true
        consume(code, PLACED) { false }
        val rest = code.toString()
        val blocks = BLOCK_LITERAL.findAll(rest).flatMap { it.groupValues[2].lineSequence() }.map(String::trim)
        val literals = LITERAL.findAll(rest).toList()
        if ((blocks + literals.map { it.groupValues[2] }).any { looseLeaves(it, place) }) return true
        return handles(rest, literals, place.atRoot)
    }

    /** Blanks every match of [shapes] in [code] so nothing in it is judged twice; true once a path of one [leaves]. */
    private fun consume(code: StringBuilder, shapes: List<Regex>, leaves: (path: String) -> Boolean): Boolean {
        for (shape in shapes) {
            for (match in shape.findAll(code.toString())) {
                val path = if (shape.pattern.contains("<path>")) match.groups["path"]?.value else null
                if (path != null && leaves(path)) return true
                for (at in match.range) if (code[at] != '\n') code.setCharAt(at, ' ')
            }
        }
        return false
    }

    /** A constant path below the root directory or below the own project. */
    private fun placedLeaves(path: String, fromRoot: Boolean, place: Place): Boolean {
        val segments = path.split('/')
        val named = isScript(segments.last())
        val outward = UP in segments || (fromRoot && place.own != place.root)
        if (!named && !outward) return false
        if (path.any { it in WILDCARDS }) return true
        val base = if (fromRoot) place.root else place.own
        // The project is not known: only a path that stays in it, and names no script below it, is let through.
        if (base == null) return resolve("", segments) == null || (named && (segments.size > 1 || place.walks))
        val landing = resolve(base, segments) ?: return false
        return !safe(landing, place)
    }

    /** A string that is not the one constant path of a known shape. */
    private fun looseLeaves(value: String, place: Place): Boolean {
        val segments = value.replace('\\', '/').split('/')
        if (UP in segments || value == WORKING_DIRECTORY) return true
        if (!isScript(segments.last())) return false
        if (segments.size == 1) return true
        if (segments.dropLast(1).any { segment -> segment.any { it in UNKNOWN } }) return true
        val own = place.own ?: return true
        return listOf(own, place.root).any { base -> resolve(base, segments)?.let { !safe(it, place) } ?: false }
    }

    private fun handles(code: String, literals: List<MatchResult>, atRoot: Boolean): Boolean {
        if (STEPS_UP.containsMatchIn(code) || PARENT_PROJECT.containsMatchIn(code)) return true
        val constants = literals.filter { '$' !in it.value }.map { it.range }
        val stepsUp = PARENT_MEMBER.findAll(code).any { match ->
            constants.none { match.range.first in it } && ownerBefore(code, match.range.first) !in PROJECT_OWNERS
        }
        if (stepsUp) return true
        if (atRoot) return false
        return ROOT_HANDLES.containsMatchIn(code) || ROOT_PROJECT.findAll(code).any { match ->
            match.value != ROOT_NAME || !DependencyArgument.isPlainValue(code, match.range.first, match.range.last + 1)
        }
    }

    /** The name a member at [dot] is asked of, empty for anything but a plain name. */
    private fun ownerBefore(code: String, dot: Int): String {
        var end = dot
        while (end > 0 && (code[end - 1].isWhitespace() || code[end - 1] in "?!")) end--
        var start = end
        while (start > 0 && (code[start - 1].isLetterOrDigit() || code[start - 1] == '_')) start--
        val qualified = start > 0 && code[start - 1] == '.'
        return if (qualified) "" else code.substring(start, end)
    }

    /**
     * Whether [landing] is no file of another project: inside the directory of a project only when the text runs for
     * a project in that directory, and above a project only inside the own one.
     */
    private fun safe(landing: String, place: Place): Boolean = place.modules.all { module ->
        when {
            within(landing, module) -> place.own != null && within(place.own, module)
            within(module, landing) -> place.own != null && within(landing, place.own)
            else -> true
        }
    }

    private fun within(path: String, directory: String): Boolean =
        directory.isEmpty() || path == directory || path.startsWith("$directory/")

    private fun isScript(name: String): Boolean =
        name in SCRIPTS || (name.any { it in WILDCARDS } && name.contains(SCRIPT_WORD, ignoreCase = true))

    /** The repo-relative place of [segments] below [base], null when it leaves the repository. */
    private fun resolve(base: String, segments: List<String>): String? {
        val placed = ArrayList<String>()
        for (segment in base.split('/') + segments) {
            when (segment) {
                "", "." -> Unit
                UP -> if (placed.isEmpty()) return null else placed.removeAt(placed.size - 1)
                else -> placed += segment
            }
        }
        return placed.joinToString("/")
    }
}
