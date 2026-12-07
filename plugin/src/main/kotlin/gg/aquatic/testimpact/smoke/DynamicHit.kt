package gg.aquatic.testimpact.smoke

/**
 * A class a smoke root can reach whose behaviour the class graph cannot follow.
 *
 * @property className the class that loads or reflects by name, or cannot be read.
 * @property why what makes it unsafe to prove anything below it.
 * @property chain the classes from a root to [className], root first.
 * @property scope the classes it may act on.
 */
internal data class DynamicHit(
    val className: String,
    val why: String,
    val chain: List<String>,
    val scope: DynamicScope = DynamicScope.All,
) {
    fun describe(): String = "$className ($why, scope ${scope.describe()}) via ${chain.joinToString(" -> ")}"

    /** [describe] for a change in [packageName], which a [DynamicScope.Packages] scope names. */
    fun describeFor(packageName: String): String =
        if (scope is DynamicScope.Packages) "${describe()}, which acts on the package $packageName" else describe()
}
