package gg.aquatic.testimpact.smoke

/**
 * The classes the plugin descriptors of the smoke classpath name as entry points.
 *
 * @property entries `main`, `bootstrapper` and `loader` class names, sorted.
 * @property problems a descriptor that could not be read, was too large or too many of them; each makes the roots
 * untrustworthy.
 */
internal data class DescriptorRoots(val entries: Set<String>, val problems: List<String>) {
    companion object {
        val NONE = DescriptorRoots(emptySet(), emptyList())
    }
}
