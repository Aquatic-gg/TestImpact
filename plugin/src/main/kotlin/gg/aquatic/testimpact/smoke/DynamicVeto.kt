package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.seed.SeedInputs
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.seed.internal.PackageNames

/**
 * Finds the first class a smoke root reaches that loads classes by a name the bytecode graph cannot show: the class
 * graph and the seed graph follow what a constant names, but a class that reflects, loads services, looks classes up
 * or is a class loader itself may load any class of the classpath. The seed facts only say that a class calls such an
 * API, not with what argument, so any such class vetoes; the cost is precision, never recall.
 *
 * The walk goes forward from the roots: references and supertypes of the class graph, and the classes and packages a
 * class names in a string constant. A class file that cannot be read has no facts, so a root that reaches it (by a
 * reference of a readable class, or as a root itself) vetoes: what it loads is unknown.
 *
 * [loaderClasses] are the classes of a plugin jar whose nested jar holds a root that a resource of the plugin jar names: the loader hands
 * over to that known class, so the loader does not veto by what it reflects; the walk still goes through it.
 */
internal object DynamicVeto {

    fun find(
        graph: DependencyGraph,
        inputs: SeedInputs,
        rules: SeedRules,
        roots: Collection<String>,
        unreadable: Set<String>,
        loaderClasses: Set<String> = emptySet(),
    ): DynamicHit? {
        val facts = inputs.classes.groupBy { it.name }
        val inPackage = HashMap<String, MutableList<String>>()
        for (name in graph.classes) {
            for (pkg in PackageNames.namedAncestors(PackageNames.of(name))) inPackage.getOrPut(pkg) { ArrayList() }.add(name)
        }
        val parent = HashMap<String, String?>()
        val queue = ArrayDeque<String>()

        fun visit(name: String, from: String?) {
            if ((graph.facts(name) == null && name !in unreadable) || name in parent) return
            parent[name] = from
            queue.add(name)
        }

        fun chainOf(name: String): List<String> {
            val chain = ArrayList<String>()
            var current: String? = name
            while (current != null) {
                chain.add(current)
                current = parent[current]
            }
            return chain.asReversed()
        }

        for (root in roots.sorted()) {
            visit(root, null)
            graph.ownedBy(graph.owner(root)).forEach { visit(it, root) }
        }
        while (queue.isNotEmpty()) {
            val name = queue.removeFirst()
            val marked = rules.marksDynamic(PackageNames.of(name))
            val exempt = name in loaderClasses && !marked
            if (!exempt) {
                why(name, graph, facts[name].orEmpty().any { it.dynamic } || marked, unreadable)
                    ?.let { return DynamicHit(name, it, chainOf(name)) }
            } else if (name in unreadable) {
                return DynamicHit(name, "class file cannot be read", chainOf(name))
            }
            val owner = graph.owner(name)
            if (owner != name) visit(owner, name)
            graph.ownedBy(owner).forEach { visit(it, name) }
            graph.dependencies(name).forEach { visit(it.to, name) }
            for (literal in facts[name].orEmpty().flatMap { it.literals }) {
                val named = literal.removePrefix("/").removeSuffix(".")
                visit(named, name)
                inPackage[named]?.forEach { visit(it, name) }
            }
        }
        return null
    }

    private fun why(name: String, graph: DependencyGraph, dynamic: Boolean, unreadable: Set<String>): String? = when {
        name in unreadable -> "class file cannot be read"
        dynamic -> "reflects or loads by name"
        graph.facts(name)?.supertypes.orEmpty().any(::isClassLoader) -> "is a class loader"
        else -> null
    }

    private fun isClassLoader(type: String): Boolean =
        type.substringAfterLast('.').substringAfterLast('$').endsWith("ClassLoader")
}
