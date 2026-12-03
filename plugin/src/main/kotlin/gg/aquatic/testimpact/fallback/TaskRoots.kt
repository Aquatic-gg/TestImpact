package gg.aquatic.testimpact.fallback

/**
 * Where one Test task lives and what it reads, as repo-relative directories with `/` separators, `""` being the
 * repository top level.
 *
 * @property rootDir the settings directory of the build; a script directly in it, or outside it, is never a module script.
 * @property projectDir the directory of the project that owns the task.
 * @param readsEveryModule whether the script of the task's project or of a project above it may read the model of
 * another project ([BuildScriptReach.readsOtherProjects], an unreadable script counts): then every module script
 * reaches the task. Asked once, before the roots.
 * @param roots the source, resource and class-output roots of the task and the directories of the projects it reads,
 * inherits from or whose tasks it depends on: the places a change can reach it from. Asked once, on the first
 * [reachedBy] that [readsEveryModule] does not answer; null when they could not be resolved.
 */
internal class TaskRoots(
    val rootDir: String,
    val projectDir: String,
    readsEveryModule: () -> Boolean = { false },
    roots: () -> List<String>?,
) {

    constructor(rootDir: String, projectDir: String, roots: List<String>) : this(rootDir, projectDir, roots = { roots })

    private val everyModule: Boolean by lazy(readsEveryModule)
    private val known: List<String>? by lazy(roots)

    /** Whether the task lives in, or reads from, something below [directory]; null when the roots are unknown. */
    fun reachedBy(directory: String): Boolean? {
        if (everyModule) return true
        return known?.let { roots -> (roots + projectDir).any { it == directory || it.startsWith("$directory/") } }
    }
}
