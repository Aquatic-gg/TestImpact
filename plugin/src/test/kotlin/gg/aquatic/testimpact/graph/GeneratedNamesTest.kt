package gg.aquatic.testimpact.graph

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class GeneratedNamesTest {
    private val outer = FixtureClasses.name("names.GeneratedNames")
    private val target = FixtureClasses.name("names.GeneratedTarget")
    private val anonymous = "$outer\$x() says (y) z\$1"
    private val local = "$outer\$x() says (y) z\$Local"

    @Test
    fun `fixture scans cleanly with generated class names`() {
        val result = ClassGraphScanner.scan(FixtureClasses.directories)

        val known = assertIs<ClassGraphResult.Known>(result, "generated names must be readable: $result")
        assertTrue(known.unreadable.isEmpty(), "generated names must be readable: ${known.unreadable}")
    }

    @Test
    fun `classes generated inside a backtick function are in the graph`() {
        val graph = FixtureClasses.graph

        assertTrue(anonymous in graph.classes, "missing $anonymous")
        assertTrue(local in graph.classes, "missing $local")
    }

    @Test
    fun `the outer class references the generated classes and they reference the target`() {
        val graph = FixtureClasses.graph
        val outerEdges = graph.dependencies(outer)

        assertTrue(Edge(outer, anonymous, EdgeKind.REFERENCE) in outerEdges, "outer -> anonymous in $outerEdges")
        assertTrue(Edge(outer, local, EdgeKind.REFERENCE) in outerEdges, "outer -> local in $outerEdges")
        for (generated in listOf(anonymous, local)) {
            assertEquals(
                true,
                graph.dependencies(generated).any { it == Edge(generated, target, EdgeKind.REFERENCE) },
                "$generated -> target",
            )
        }
    }
}
