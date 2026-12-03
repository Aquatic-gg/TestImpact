package gg.aquatic.testimpact.select.internal

import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.graph.EdgeKind
import gg.aquatic.testimpact.select.TestTaskInput

/** The scanned classes that act on every test of a task: registered services, Kotest project configuration and `@AutoScan`. */
internal object GlobalClasses {

    fun of(input: TestTaskInput, graph: DependencyGraph): Set<String> =
        input.globalClasses + kotestConfigClasses(graph) + graph.classes.filter { name ->
            graph.facts(name)?.references?.any(EngineCatalog::isKotestGlobalReference) == true
        }

    /** Scanned classes with a supertype chain, however long, to a Kotest project or package configuration. */
    private fun kotestConfigClasses(graph: DependencyGraph): Set<String> {
        val found = HashSet<String>()
        val pending = ArrayDeque<String>(EngineCatalog.kotestGlobalSupertypes)
        while (pending.isNotEmpty()) {
            for (edge in graph.explicitDependentsOf(pending.removeLast())) {
                if (edge.kind == EdgeKind.SUPERTYPE && found.add(edge.from)) pending.add(edge.from)
            }
        }
        return found
    }
}
