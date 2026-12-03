package gg.aquatic.testimpact.fallback

/**
 * Decides whether a changed build script of one module can reach a task. A script configures its own project and the
 * projects below it; what it changes reaches another project through that project's class path, through a task the
 * Test task depends on, or through a text of the build that gets hold of other projects ([BuildReach]), all of which
 * [TaskRoots] covers. A script that names other projects, the root or the build, a module with such a script at or
 * below it, a script outside the directory of every project, a convention plugin and everything outside the module scripts
 * stays a full run; `project(..)` is allowed
 * only as a plain dependency argument, see [DependencyArgument]. Pure: the texts are read by the caller.
 */
internal object BuildScriptReach {

    enum class Reach {
        /** Not a script this narrowing covers: the root script, settings, a script plugin or a convention plugin. */
        NOT_A_MODULE_SCRIPT,

        /**
         * The script, or an unreadable side of it, may configure projects beyond its own, or the projects the task reads
         * could not be resolved, or the file lies in no project directory of the build.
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
            """|gradle\s*\.|BuildServiceRegistry|registerIfAbsent|sharedServices|getSharedServices""" +
            """|System\s*(?:\.&|::|\.)\s*(?:\*|properties|getProperties|setProperty|setProperties|clearProperty)(?!\w))""",
    )

    /**
     * @param path repo-relative path of the side.
     * @param content its text, null when it could not be read.
     * @param projects the repo-relative directories of the projects of the build, null when they are not known. Only a
     * file directly in one of them is a module script: one anywhere else (a test fixture below `src/`, a folder no
     * project lives in, the default folder of a project placed elsewhere) is read by something unknown, by a path or
     * as a build of its own, and stays wide.
     * @param below the texts of every project script at or below a repo-relative directory, the changed one included:
     * `""` for a project without a script, null for a script that cannot be read or lies outside the repository. What
     * the changed file sets is read by those scripts without a name that leaves the project (a property of
     * `gradle.properties`, an inherited extra property), so an unchanged one that writes into the root or a parent
     * carries the change as far as the changed one would. Asked only once the changed side itself stays in its module.
     */
    fun reaches(
        path: String,
        content: String?,
        task: TaskRoots,
        projects: Set<String>?,
        below: (directory: String) -> List<String?>,
    ): Reach {
        val segments = path.replace('\\', '/').trimStart('/').split('/')
        if (segments.last() !in SCRIPTS) return Reach.NOT_A_MODULE_SCRIPT
        val directories = segments.dropLast(1)
        if (directories.any { it in LOGIC_DIRECTORIES }) return Reach.NOT_A_MODULE_SCRIPT
        val directory = directories.joinToString("/")
        val belowRoot = directory.isNotEmpty() && directory != task.rootDir &&
            (task.rootDir.isEmpty() || directory.startsWith(task.rootDir + "/"))
        if (!belowRoot) return Reach.NOT_A_MODULE_SCRIPT
        if (projects == null || directory !in projects) return Reach.CROSS_PROJECT
        if (content == null || crossProject(content)) return Reach.CROSS_PROJECT
        if (below(directory).any { it == null || crossProject(it) }) return Reach.CROSS_PROJECT
        return when (task.reachedBy(directory)) {
            true -> Reach.REACHED
            false -> Reach.NOT_REACHED
            null -> Reach.CROSS_PROJECT
        }
    }

    /**
     * Whether the script of a project may get hold of another project (`project(":b").version`, `findProject`,
     * `tasks.getByPath`, a walk such as `allprojects*.version`), see [ProjectAccess]: then a change to any module script
     * can reach any task, whatever its roots say. A plain dependency on a project and a configuration block
     * `subprojects { }` are no such access.
     */
    fun readsOtherProjects(text: String): Boolean = ProjectAccess.reaches(text, shared = false)

    /**
     * The changed script, and every project script at or below its module, is judged by the strictest reading: every
     * mention of a name that leaves the project, also in a comment, and every access [ProjectAccess] knows.
     */
    private fun crossProject(text: String): Boolean =
        CROSS_PROJECT_TOKENS.containsMatchIn(text) || ProjectAccess.reaches(text, shared = true)
}
