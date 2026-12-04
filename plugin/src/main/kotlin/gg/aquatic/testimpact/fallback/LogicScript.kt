package gg.aquatic.testimpact.fallback

/**
 * What a changed build-logic file is, independent of any task: the plugin ids it can have, or why it cannot be judged.
 *
 * @property ids the plugin ids of the script, empty when [unresolved] is set.
 * @property unresolved why every task keeps the full run, null when the script can be judged per task.
 */
internal class LogicScript private constructor(val ids: Set<String>, val unresolved: String?) {

    companion object {
        /** Judges the script at [path] from its text on both sides and the logic build around it, see [LogicPlugins] and [LogicEscape]. */
        fun of(path: String, before: String?, after: String?, logic: LogicSources): LogicScript {
            val ids = LogicPlugins.idsOf(path, before, after, logic.roots)
                ?: return LogicScript(emptySet(), "$path is not a precompiled script plugin that could be read on both sides")
            val escape = LogicEscape.escapes(path, before, after, logic)
            return if (escape != null) LogicScript(emptySet(), escape) else LogicScript(ids, null)
        }
    }
}
