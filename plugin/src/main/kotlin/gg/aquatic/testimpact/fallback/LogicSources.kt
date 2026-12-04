package gg.aquatic.testimpact.fallback

/**
 * The build logic of one build as text: the sources of its convention plugins and script plugins. Paths are
 * repo-relative with `/` separators.
 *
 * @property texts the scripts and sources by path that were read below `buildSrc`, `build-logic` and `gradle` of the
 * build and below the builds its settings include by a constant path inside the repository; null when they could not
 * all be read: the caller then assumes the worst.
 */
internal class LogicSources(val texts: Map<String, String>?) {

    /** Whether the text of the script at [path] is among [texts], so it is judged there. */
    fun covers(path: String): Boolean = texts?.containsKey(path) == true
}
