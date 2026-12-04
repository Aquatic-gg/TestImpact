package gg.aquatic.testimpact.smoke

/**
 * The ways the harness asks the plugin and decides what a change needs; none reads the plugin's own reach. The roots decide
 * the expectation, the classpath only decides whether a reflective test framework sits in the universe: the full harness
 * classpath does, and its service-loaded classes make the dynamic-loading rung answer `run` for nearly everything.
 */
internal enum class SmokeOracle(val id: String, val label: String, val everyClass: Boolean, val arguments: List<String>) {
    /** Every universe class is a root: any universe jar entry that differs, or a non-class input, needs a run. */
    ALL_ROOTS("roots-all", "every class a root", true, listOf("-Psmoke.roots=*")),

    /** The configured roots: a changed class the smoke run loaded, a killed smoke test, or a non-class input needs a run. */
    DEFAULT_ROOTS("roots-default", "the configured roots", false, emptyList()),

    PLUGIN_ALL_ROOTS("plugins-roots-all", "every class a root on the plugin classpath", true, listOf("-Psmoke.roots=*", "-Psmoke.universe=plugins")),

    PLUGIN_DEFAULT_ROOTS("plugins-roots-default", "the configured roots on the plugin classpath", false, listOf("-Psmoke.universe=plugins")),
}
