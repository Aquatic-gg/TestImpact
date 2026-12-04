package gg.aquatic.testimpact.fallback

/**
 * What the change rules may narrow for one task, and how. A changed build script is never narrowed: it keeps the
 * full run whatever the task.
 *
 * @property dataFiles whether a documentation or data file in a source tree is left to the seed selection, which runs
 * everything only when a string of the task names it, instead of a full run for its kind alone.
 * @property dataNamed whether a build script the task depends on names the data file at a repo-relative path (a code
 * generator input, a `processResources { from(..) }` directory), see [ScriptNaming], or the declared input files and
 * system property values of the task do, see [InputNaming]: such a file keeps its full run.
 */
internal class TaskReach(
    val dataFiles: Boolean,
    private val dataNamed: (path: String) -> Boolean = { false },
) {
    fun dataNamed(path: String): Boolean = dataNamed.invoke(path)

    companion object {
        /** No narrowing: every file of an unknown kind forces the full run. */
        val NONE = TaskReach(false)
    }
}
