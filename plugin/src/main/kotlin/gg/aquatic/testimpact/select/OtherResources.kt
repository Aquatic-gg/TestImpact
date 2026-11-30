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
 *
 * A path that still exists and matches no entry is not on the classpath under any of its tails, so it is ignored.
 * A path that is gone (the old side of a delete, rename or move) cannot be judged that way: the build output shows
 * only the state after the change and the copy rules are unknown, so nothing tells whether or under which tail the
 * build copied it. Every tail of it is seeded, the bare file name included; a tail that is no entry or lies at the root
 * forces the full run, as the delete of a resource does, so a gone side always runs the task in full.
 */
internal object OtherResources {

    fun seeds(others: List<OtherChange>, resources: List<ResourceFacts>): List<Seed> {
        if (others.isEmpty()) return emptyList()
        val entries = resources.filter { it.onClassRoot }.mapTo(HashSet()) { it.path.replace('\\', '/').removePrefix("/") }
        val seeds = ArrayList<Seed>()
        for (other in others) {
            val gone = other.gone.mapTo(HashSet(), ::normalized)
            val found = TreeSet<String>()
            for (path in other.paths.map(::normalized)) {
                val tails = tailsOf(path)
                if (path in gone) found.addAll(tails) else tails.filterTo(found) { it in entries }
            }
            if (found.isNotEmpty()) seeds.add(Seed(other.origin, emptyList(), emptyList(), resources = found.toList()))
        }
        return seeds
    }

    private fun normalized(path: String): String = path.replace('\\', '/').trimStart('/')

    /** The whole [path] and every tail of it that starts after a `/`. */
    private fun tailsOf(path: String): List<String> {
        val found = ArrayList<String>()
        var start = 0
        while (start < path.length) {
            found.add(path.substring(start))
            val slash = path.indexOf('/', start)
            if (slash < 0) break
            start = slash + 1
        }
        return found
    }
}
