package gg.aquatic.testimpact.fallback

/**
 * Decides whether a changed build script of one module can reach a task. A script configures its own project and the
 * projects below it, and what it changes of the others arrives only through their class path, which the roots of a
 * task show. A script that names other projects, the root or the build, a convention plugin and everything outside the
 * module scripts stays a full run. Pure: the content of the side is read by the caller.
 */
internal object BuildScriptReach {

    enum class Reach {
        /** Not a script this narrowing covers: the root script, settings, a script plugin or a convention plugin. */
        NOT_A_MODULE_SCRIPT,

        /** The script, or an unreadable side of it, may configure projects beyond its own. */
        CROSS_PROJECT,

        /** The task lives in the module or reads its output. */
        REACHED,

        /** The task lives elsewhere and reads nothing the module produces. */
        NOT_REACHED,
    }

    private val SCRIPTS = setOf("build.gradle", "build.gradle.kts", "gradle.properties")
    private val LOGIC_DIRECTORIES = setOf("gradle", "buildSrc", "build-logic")
    private val CROSS_PROJECT_TOKENS = Regex(
        """\b(?:allprojects|subprojects|rootProject|getRootProject|findProject|evaluationDependsOn\w*|configure\s*\(""" +
            """|(?:parent|getParent|childProjects|getChildProjects|getAllprojects|getSubprojects|getByPath|findByPath)(?!\w)""" +
            """|gradle\s*\.)""",
    )
    private val PROJECT_CALL = Regex("""\bproject\s*\(""")

    /**
     * @param path repo-relative path of the side.
     * @param content its text, null when it could not be read.
     */
    fun reaches(path: String, content: String?, task: TaskRoots): Reach {
        val segments = path.replace('\\', '/').trimStart('/').split('/')
        if (segments.last() !in SCRIPTS) return Reach.NOT_A_MODULE_SCRIPT
        val directories = segments.dropLast(1)
        if (directories.any { it in LOGIC_DIRECTORIES }) return Reach.NOT_A_MODULE_SCRIPT
        val directory = directories.joinToString("/")
        val belowRoot = directory.isNotEmpty() && directory != task.rootDir &&
            (task.rootDir.isEmpty() || directory.startsWith(task.rootDir + "/"))
        if (!belowRoot) return Reach.NOT_A_MODULE_SCRIPT
        if (content == null || crossProject(content)) return Reach.CROSS_PROJECT
        return if (task.reachedBy(directory)) Reach.REACHED else Reach.NOT_REACHED
    }

    private fun crossProject(text: String): Boolean =
        CROSS_PROJECT_TOKENS.containsMatchIn(text) ||
            PROJECT_CALL.findAll(text).any { assigned(text, it.range.first) || projectIsUsed(text, it.range.last + 1) }

    /** Whether the `project(...)` call at [at] is the value of an assignment, so the project is used beyond a dependency. */
    private fun assigned(text: String, at: Int): Boolean {
        var before = at - 1
        while (before >= 0 && text[before].isWhitespace()) before--
        return before >= 0 && text[before] == '='
    }

    /**
     * Whether the `project(...)` call whose arguments start at [from] is followed by a block or a member access, also
     * through the calls it is an argument of (`with(project(":x")) { }`).
     */
    private fun projectIsUsed(text: String, from: Int): Boolean {
        var depth = 1
        var at = from
        while (at < text.length && depth > 0) {
            when (text[at]) {
                '(' -> depth++
                ')' -> depth--
            }
            at++
        }
        if (depth > 0) return true
        while (at < text.length && (text[at].isWhitespace() || text[at] == ')')) at++
        return at < text.length && text[at] in "{.?!"
    }
}
