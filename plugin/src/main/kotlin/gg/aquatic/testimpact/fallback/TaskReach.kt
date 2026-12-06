package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.change.FileSnapshot

/**
 * What the change rules may narrow for one task, and how. A changed build script keeps the full run unless [scripts]
 * shows from the build model that the task cannot be affected; a precompiled script plugin or applied script is judged
 * by [buildLogic] first.
 *
 * @property dataFiles whether a documentation or data file in a source tree is left to the seed selection, which runs
 * everything only when a string of the task names it, instead of a full run for its kind alone.
 * @property buildLogic what a changed build-logic file means for the task, see [LogicReach]; unresolved by default, so
 * the file is left to [scripts].
 * @property dataNamed whether a build script the task depends on names the data file at a repo-relative path (a code
 * generator input, a `processResources { from(..) }` directory), see [ScriptNaming], or the declared input files and
 * system property values of the task do, see [InputNaming]: such a file keeps its full run.
 * @property scripts what a changed build script at a repo-relative path means for the task; null keeps every script on
 * the full run.
 */
internal class TaskReach(
    val dataFiles: Boolean,
    private val buildLogic: (FileSnapshot) -> LogicVerdict = { LogicVerdict.Unresolved("not judged") },
    private val dataNamed: (path: String) -> Boolean = { false },
    private val scripts: ((path: String) -> ScriptReach)? = null,
) {
    fun dataNamed(path: String): Boolean = dataNamed.invoke(path)

    fun buildLogic(side: FileSnapshot): LogicVerdict = buildLogic.invoke(side)

    fun scripts(path: String): ScriptReach = scripts?.invoke(path) ?: ScriptReach.Full("", perTask = false)

    /** Whether a changed build-logic file cannot affect the task: the change rules let it pass, so it is no unknown seed. */
    fun cleared(side: FileSnapshot): Boolean = when (buildLogic(side)) {
        LogicVerdict.NotApplied -> true
        LogicVerdict.Applied -> false
        is LogicVerdict.Unresolved -> scripts(side.path) == ScriptReach.Unreached
    }

    companion object {
        /** No narrowing: every file of an unknown kind and every build script forces the full run. */
        val NONE = TaskReach(false)
    }
}
