package gg.aquatic.testimpact.fallback

/** What a changed module build script means for one task. */
internal sealed interface ScriptReach {
    /** The build model shows the task cannot be affected by the change: the script is left out of the full-run rules. */
    object Unreached : ScriptReach

    /**
     * The script keeps the `build-logic` full run.
     *
     * @property detail what to tell the user, naming the script; empty for the plain rule.
     * @property perTask whether the answer depends on the task, as opposed to the script and the repository alone.
     */
    data class Full(val detail: String, val perTask: Boolean) : ScriptReach
}
