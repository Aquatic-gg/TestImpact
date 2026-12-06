package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.seed.SeedInputs
import gg.aquatic.testimpact.select.Seed

/**
 * Finds a changed class that the smoke classpath names but does not hold: a class of an output the smoke run loads
 * while the configured classpath leaves it out (a test output of another project), or a class deleted while a compiled
 * class, a literal or a service file still names it. Only the exact name counts, or a class nested in a changed class,
 * since a source lists its top-level classes only and a nested one may be gone. A package or a computed name does not:
 * a unit test beside a class that reflects is still code the smoke run cannot load.
 */
internal object AbsentClasses {

    /** The first such name as a sentence, or null. [held] are the class names of the classpath, readable or not. */
    fun named(seeds: List<Seed>, graph: DependencyGraph, held: Set<String>, inputs: SeedInputs): String? {
        val changed = LinkedHashMap<String, String>()
        for (seed in seeds) {
            for (name in seed.classes) changed.putIfAbsent(name, seed.origin)
        }
        if (changed.isEmpty()) return null
        fun origin(name: String): String? = if (name in held) null else source(name, changed)
        for (from in graph.classes) {
            for (edge in graph.dependencies(from)) {
                val origin = origin(edge.to) ?: continue
                return describe(origin, edge.to, "the class $from uses it")
            }
        }
        for (facts in inputs.classes.sortedBy { it.name }) {
            for (literal in facts.literals) {
                val name = literal.removePrefix("/").removeSuffix(".").replace('/', '.')
                val origin = origin(name) ?: continue
                return describe(origin, name, "the class ${facts.name} holds its name")
            }
            for (provision in facts.provides) {
                for (provider in provision.providers) {
                    val origin = origin(provider) ?: continue
                    return describe(origin, provider, "the class ${facts.name} provides it as ${provision.service}")
                }
            }
        }
        for (resource in inputs.resources.sortedBy { it.path }) {
            for (token in resource.tokens) {
                val origin = origin(token) ?: continue
                return describe(origin, token, "the resource ${resource.path} names it")
            }
        }
        return null
    }

    private fun describe(origin: String, name: String, how: String): String =
        "$origin declares $name, which the smoke classpath does not hold while $how"

    /** The source of [name]: the changed file that declares it or the nearest class it is nested in. */
    private fun source(name: String, changed: Map<String, String>): String? {
        var current = name
        while (true) {
            changed[current]?.let { return it }
            val cut = current.lastIndexOf('$')
            if (cut <= 0) return null
            current = current.substring(0, cut)
        }
    }
}
