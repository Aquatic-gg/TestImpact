package gg.aquatic.testimpact.smoke

import java.nio.file.Path

/**
 * The classes the plugin descriptors of the smoke classpath name as entry points.
 *
 * @property entries `main`, `bootstrapper` and `loader` class names, sorted.
 * @property problems a descriptor that could not be read, was too large or too many of them; each makes the roots
 * untrustworthy.
 * @property harness the elements of the classpath that are no plugin jar: every directory, and every jar whose
 * descriptors name no entry point. The harness, a library it calls, a plugin's class directory. The test framework or
 * the harness loads their classes, not a server at a known class, so every class of them counts as loaded.
 */
internal data class DescriptorRoots(val entries: Set<String>, val problems: List<String>, val harness: List<Path> = emptyList()) {
    companion object {
        val NONE = DescriptorRoots(emptySet(), emptyList())
    }
}
