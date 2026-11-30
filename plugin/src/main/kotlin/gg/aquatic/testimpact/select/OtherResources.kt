package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.seed.ResourceFacts

/**
 * Finds the changed files that a build copies onto the classpath from outside its resource folders (a
 * `processResources` `from(...)` of a directory the plugin does not know, a generated folder). Such a file is a
 * resource candidate when its repo path ends with an entry of a class root of the task: the build copies it under
 * that entry name.
 *
 * A match only ever adds a seed, so a path that merely shares a suffix with an unrelated entry can turn the task
 * full or select more, never fewer tests than ignoring the file would. Entries of a source folder do not count:
 * only what the classpath really holds can be read.
 */
internal object OtherResources {

    fun seeds(others: List<OtherChange>, resources: List<ResourceFacts>): List<Seed> {
        if (others.isEmpty()) return emptyList()
        val entries = resources.filter { it.onClassRoot }.mapTo(HashSet()) { it.path.replace('\\', '/').removePrefix("/") }
        if (entries.isEmpty()) return emptyList()
        val seeds = ArrayList<Seed>()
        for (other in others) {
            val matched = other.paths.flatMap { entriesOf(it, entries) }.distinct().sorted()
            if (matched.isNotEmpty()) seeds.add(Seed(other.origin, emptyList(), emptyList(), resources = matched))
        }
        return seeds
    }

    /** Every tail of [path] that starts after a `/` (and the whole path) which is an entry. */
    private fun entriesOf(path: String, entries: Set<String>): List<String> {
        val normalized = path.replace('\\', '/').trimStart('/')
        val found = ArrayList<String>()
        var start = 0
        while (start < normalized.length) {
            val tail = normalized.substring(start)
            if (tail in entries) found.add(tail)
            val slash = normalized.indexOf('/', start)
            if (slash < 0) break
            start = slash + 1
        }
        return found
    }
}
