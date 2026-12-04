package gg.aquatic.testimpact.smoke

import java.nio.file.Path

/**
 * The classes the plugin descriptors of the smoke classpath name as entry points.
 *
 * @property entries `main`, `bootstrapper` and `loader` class names, sorted.
 * @property problems a descriptor that could not be read, was too large or too many of them; each makes the roots
 * untrustworthy.
 * @property harness the class directories that carry no descriptor while another element of the classpath does: a
 * project's own output that the test framework loads, not the server, so no root needs to reach it; empty when no element
 * carries a descriptor.
 */
internal data class DescriptorRoots(val entries: Set<String>, val problems: List<String>, val harness: List<Path> = emptyList()) {
    companion object {
        val NONE = DescriptorRoots(emptySet(), emptyList())
    }
}
