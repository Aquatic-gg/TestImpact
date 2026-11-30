package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.seed.ResourceFacts
import java.util.TreeSet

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
        val directories = entries.mapNotNullTo(HashSet()) { it.substringBeforeLast('/', "").ifEmpty { null } }
        val seeds = ArrayList<Seed>()
        for (other in others) {
            val matched = seedPaths(other.paths.map { it.replace('\\', '/').trimStart('/') }, entries, directories)
            if (matched.isNotEmpty()) seeds.add(Seed(other.origin, emptyList(), emptyList(), resources = matched))
        }
        return seeds
    }

    /**
     * The entry names a change touches. After a rename or a delete only one side may still exist, so the side that
     * matches no entry is seeded as well when its partner matched (it is no entry now and forces the full run, as a
     * rename of a resource does); a change where no side matches an entry still seeds the sides that lie in the
     * directory of an entry, where the copied file may have been.
     */
    private fun seedPaths(paths: List<String>, entries: Set<String>, directories: Set<String>): List<String> {
        val found = TreeSet<String>()
        val prefixes = HashSet<String>()
        val unmatched = ArrayList<String>()
        for (path in paths) {
            val tails = entriesOf(path, entries)
            if (tails.isEmpty()) unmatched.add(path)
            for (tail in tails) {
                found.add(tail)
                prefixes.add(path.substring(0, path.length - tail.length))
            }
        }
        for (path in unmatched) {
            if (found.isNotEmpty()) {
                val prefix = prefixes.firstOrNull { path.length > it.length && path.startsWith(it) }
                found.add(if (prefix == null) path else path.substring(prefix.length))
            } else {
                found.addAll(tailsInDirectories(path, directories))
            }
        }
        return found.toList()
    }

    /** Every tail of [path] that starts at a directory name which is the directory of an entry. */
    private fun tailsInDirectories(path: String, directories: Set<String>): List<String> {
        val directory = path.substringBeforeLast('/', "")
        if (directory.isEmpty()) return emptyList()
        val found = ArrayList<String>()
        var start = 0
        while (start < directory.length) {
            if (directory.substring(start) in directories) found.add(path.substring(start))
            val slash = directory.indexOf('/', start)
            if (slash < 0) break
            start = slash + 1
        }
        return found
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
