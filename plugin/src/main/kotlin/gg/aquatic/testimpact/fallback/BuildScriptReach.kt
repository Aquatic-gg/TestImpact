package gg.aquatic.testimpact.fallback

/**
 * Decides whether a changed build script of one module can reach a task. A script configures its own project and the
 * projects below it; what it changes reaches another project through that project's class path, through a task the
 * Test task depends on, or through a script that reads the module's model ([readsOtherProjects]), all of which
 * [TaskRoots] covers. A script that names other projects, the root or the build, a convention plugin and everything
 * outside the module scripts stays a full run; `project(..)` is allowed only as a plain dependency argument, see
 * [DependencyArgument]. Pure: the content of the side is read by the caller.
 */
internal object BuildScriptReach {

    enum class Reach {
        /** Not a script this narrowing covers: the root script, settings, a script plugin or a convention plugin. */
        NOT_A_MODULE_SCRIPT,

        /**
         * The script, or an unreadable side of it, may configure projects beyond its own, or the projects the task reads
         * could not be resolved.
         */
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
            """|(?:parent|getParent|childProjects|getChildProjects|getAllprojects|getSubprojects|getByPath|findByPath|getGradle)(?!\w)""" +
            """|gradle\s*\.)""",
    )

    /** What a script uses to read the model of another project: a lookup, or a walk over the projects. */
    private val READING_TOKENS = Regex(
        """\b(?:findProject|getByPath|findByPath|childProjects|getChildProjects|evaluationDependsOn)""" +
            """|\b(?:allprojects|subprojects|getAllprojects\s*\(\s*\)|getSubprojects\s*\(\s*\))\s*\.""",
    )
    private val PROJECT_CALL = Regex("""\bproject\s*\(""")

    /** The Groovy call without parentheses, `project ':x', { }`, only outside a string literal. */
    private val PROJECT_QUOTED = Regex("""\bproject\s*['"]""")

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
        return when (task.reachedBy(directory)) {
            true -> Reach.REACHED
            false -> Reach.NOT_REACHED
            null -> Reach.CROSS_PROJECT
        }
    }

    /**
     * Whether the script of the task's project, or of a project above it, may read the model of another project
     * (`project(":b").version`, `findProject`, `tasks.getByPath`, a walk over `allprojects`): then a change to any module
     * script can reach the task, whatever its roots say. A plain dependency on a project is no such read.
     */
    fun readsOtherProjects(text: String): Boolean = READING_TOKENS.containsMatchIn(text) || namesProject(text)

    private fun crossProject(text: String): Boolean = CROSS_PROJECT_TOKENS.containsMatchIn(text) || namesProject(text)

    private fun namesProject(text: String): Boolean =
        PROJECT_QUOTED.findAll(text).any { outsideString(text, it.range.first) } ||
            PROJECT_CALL.findAll(text).any { !DependencyArgument.isPlain(text, it.range.first, it.range.last + 1) }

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
}
