package gg.aquatic.testimpact.smoke

/**
 * A class a smoke root can reach whose behaviour the class graph cannot follow.
 *
 * @property className the class that loads or reflects by name, or cannot be read.
 * @property why what makes it unsafe to prove anything below it.
 * @property chain the classes from a root to [className], root first.
 */
internal data class DynamicHit(val className: String, val why: String, val chain: List<String>) {
    fun describe(): String = "$className ($why) via ${chain.joinToString(" -> ")}"
}
