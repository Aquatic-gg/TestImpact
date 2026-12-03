package gg.aquatic.testimpact.fallback

/**
 * What the change rules may narrow for one task, and how.
 *
 * @property dataFiles whether a documentation or data file in a source tree is left to the seed selection, which runs
 * everything only when a string of the task names it, instead of a full run for its kind alone.
 * @property script judges one side of a changed build script for the task: `base` is the side at the merge base.
 */
internal class TaskReach(
    val dataFiles: Boolean,
    private val script: (path: String, base: Boolean) -> BuildScriptReach.Reach,
) {
    fun script(path: String, base: Boolean): BuildScriptReach.Reach = script.invoke(path, base)

    companion object {
        /** No narrowing: every build script and every file of an unknown kind forces the full run. */
        val NONE = TaskReach(false) { _, _ -> BuildScriptReach.Reach.NOT_A_MODULE_SCRIPT }
    }
}
