package gg.aquatic.testimpact.fallback

/**
 * Where one Test task lives and what it reads, as repo-relative directories with `/` separators, `""` being the
 * repository top level.
 *
 * @property rootDir the settings directory of the build; a script directly in it, or outside it, is never a module script.
 * @property projectDir the directory of the project that owns the task.
 * @property roots the source, resource and class-output roots of the task: the places a change can reach it from.
 */
internal class TaskRoots(val rootDir: String, val projectDir: String, val roots: List<String>) {

    /** Whether the task lives in, or reads from, something below [directory]. */
    fun reachedBy(directory: String): Boolean =
        (roots + projectDir).any { it == directory || it.startsWith("$directory/") }
}
