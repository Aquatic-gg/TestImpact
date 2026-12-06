package gg.aquatic.testimpact.smoke

/**
 * The smoke roots resolved against the classes of the smoke classpath.
 *
 * @property names top-level class names that are roots, sorted; every class of the classpath when [everything].
 * @property everything no descriptor names an entry point, so nothing tells a plugin from the harness and any class may
 * be loaded.
 * @property problems a root that names no class of the classpath, a bad pattern or an unreadable descriptor.
 */
internal data class ResolvedRoots(
    val names: List<String>,
    val everything: Boolean,
    val problems: List<String>,
)
