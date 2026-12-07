package gg.aquatic.testimpact.select.internal

import gg.aquatic.testimpact.graph.Edge
import gg.aquatic.testimpact.graph.EdgeKind
import gg.aquatic.testimpact.seed.ResourceFacts
import gg.aquatic.testimpact.seed.SeedFacts
import gg.aquatic.testimpact.seed.SeedGraph
import gg.aquatic.testimpact.seed.SeedKind
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.seed.ServiceProvision
import gg.aquatic.testimpact.select.Seed
import gg.aquatic.testimpact.select.internal.FactsBuilder.ABSTRACT
import gg.aquatic.testimpact.select.internal.FactsBuilder.PUBLIC
import gg.aquatic.testimpact.select.internal.FactsBuilder.facts
import gg.aquatic.testimpact.select.internal.FactsBuilder.graph
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ReverseReachTest {

    private fun seed(vararg classes: String, keys: List<String> = emptyList()) = Seed("change.kt", classes.toList(), keys)

    @Test
    fun `path runs from the seed outward with edge kinds`() {
        val graph = graph(
            facts("m.Core"),
            facts("m.Service", references = listOf("m.Core")),
            facts("t.ServiceTest", references = listOf("m.Service")),
        )
        val result = ReverseReach.reach(graph, listOf(seed("m.Core")), setOf("t.ServiceTest"))
        val path = result.pathTo("t.ServiceTest")
        assertEquals("change.kt", path?.origin)
        assertEquals("m.Core", path?.start)
        assertEquals(
            listOf(
                Edge("m.Service", "m.Core", EdgeKind.REFERENCE),
                Edge("t.ServiceTest", "m.Service", EdgeKind.REFERENCE),
            ),
            path?.edges,
        )
    }

    @Test
    fun `a changed supertype reaches the subclass with a supertype edge`() {
        val graph = graph(
            facts("m.Base", ABSTRACT or PUBLIC),
            facts("t.SubTest", supertypes = listOf("m.Base")),
        )
        val result = ReverseReach.reach(graph, listOf(seed("m.Base")), setOf("t.SubTest"))
        assertEquals(listOf(EdgeKind.SUPERTYPE), result.pathTo("t.SubTest")?.edges?.map { it.kind })
    }

    @Test
    fun `equal length alternatives pick the same path every time`() {
        val graph = graph(
            facts("m.Core"),
            facts("m.B", references = listOf("m.Core")),
            facts("m.A", references = listOf("m.Core")),
            facts("t.T", references = listOf("m.A", "m.B")),
        )
        val paths = (1..3).map {
            ReverseReach.reach(graph, listOf(seed("m.Core")), setOf("t.T")).pathTo("t.T")?.edges?.map { it.from }
        }
        assertEquals(listOf("m.A", "t.T"), paths.first())
        assertEquals(1, paths.toSet().size)
    }

    @Test
    fun `a seed class that is itself a candidate is selected with an empty path`() {
        val graph = graph(facts("t.T"))
        val path = ReverseReach.reach(graph, listOf(seed("t.T")), setOf("t.T")).pathTo("t.T")
        assertEquals(emptyList(), path?.edges)
        assertEquals("t.T", path?.start)
    }

    @Test
    fun `a nested seed class is covered through its owner`() {
        val graph = graph(
            facts("m.Outer"),
            facts("m.Outer\$Inner", outer = "m.Outer"),
            facts("t.T", references = listOf("m.Outer\$Inner")),
        )
        val result = ReverseReach.reach(graph, listOf(seed("m.Outer")), setOf("t.T"))
        assertEquals(listOf("t.T"), result.selected)
        assertEquals("m.Outer\$Inner", result.pathTo("t.T")?.start)
    }

    @Test
    fun `a facade class is reached through the source key`() {
        val graph = graph(
            facts("m.Util", sourceFile = "Util.kt"),
            facts("m.UtilKt", sourceFile = "Util.kt"),
            facts("t.T", references = listOf("m.UtilKt")),
        )
        val byName = ReverseReach.reach(graph, listOf(seed("m.Util")), setOf("t.T"))
        assertEquals(emptyList(), byName.selected)
        val byKey = ReverseReach.reach(graph, listOf(seed("m.Util", keys = listOf("m/Util.kt"))), setOf("t.T"))
        assertEquals(listOf("t.T"), byKey.selected)
    }

    @Test
    fun `a class reached only through a nested class selects the top level class`() {
        val graph = graph(
            facts("m.Core"),
            facts("t.T"),
            facts("t.T\$1", outer = "t.T", references = listOf("m.Core")),
        )
        val result = ReverseReach.reach(graph, listOf(seed("m.Core")), setOf("t.T"))
        assertEquals(listOf("t.T"), result.selected)
        assertEquals("t.T\$1", result.pathTo("t.T")?.edges?.last()?.from)
    }

    @Test
    fun `reference cycles end`() {
        val graph = graph(
            facts("m.A", references = listOf("m.B")),
            facts("m.B", references = listOf("m.A")),
            facts("t.T", references = listOf("m.A")),
            facts("t.Other"),
        )
        val result = ReverseReach.reach(graph, listOf(seed("m.A")), setOf("t.T", "t.Other"))
        assertEquals(listOf("t.T"), result.selected)
        assertNull(result.pathTo("t.Other"))
        assertNotNull(result.pathToClass("m.B"))
        assertNull(result.pathToClass("t.Other"))
    }

    @Test
    fun `an unscanned seed selects nothing`() {
        val graph = graph(facts("t.T"))
        assertEquals(emptyList(), ReverseReach.reach(graph, listOf(seed("nope.X")), setOf("t.T")).selected)
    }

    @Test
    fun `a resource seed without the seed graph is rejected instead of selecting nothing`() {
        val graph = graph(facts("t.T"))
        val seed = Seed("app.yml", emptyList(), emptyList(), resources = listOf("app.yml"))
        assertFailsWith<IllegalArgumentException> { ReverseReach.reach(graph, listOf(seed), setOf("t.T")) }
    }

    @Test
    fun `the origin follows the seed that reached the class`() {
        val graph = graph(
            facts("m.A"),
            facts("m.B"),
            facts("t.FromB", references = listOf("m.B")),
        )
        val seeds = listOf(Seed("a.kt", listOf("m.A"), emptyList()), Seed("b.kt", listOf("m.B"), emptyList()))
        assertEquals("b.kt", ReverseReach.reach(graph, seeds, setOf("t.FromB")).pathTo("t.FromB")?.origin)
    }

    private val seedGraph = SeedGraph.of(
        listOf(SeedFacts("m.Loader", emptyList(), dynamic = false, loadsResources = true, provides = emptyList())),
        listOf(ResourceFacts("app.yml", listOf("m.Defs"), descriptor = true)),
        SeedRules.NONE,
    )

    private val resourceGraph = graph(
        facts("m.Defs"),
        facts("m.Loader"),
        facts("t.LoaderTest", references = listOf("m.Loader")),
        facts("t.Other", references = listOf("m.Defs")),
    )

    @Test
    fun `a path through a resource node carries the seed kind of each hop`() {
        val result = ReverseReach.reach(resourceGraph, listOf(seed("m.Defs")), setOf("t.LoaderTest"), seedGraph)
        val path = result.pathTo("t.LoaderTest")
        assertEquals(
            listOf(
                Edge("/app.yml", "m.Defs", EdgeKind.REFERENCE),
                Edge("m.Loader", "/app.yml", EdgeKind.REFERENCE),
                Edge("t.LoaderTest", "m.Loader", EdgeKind.REFERENCE),
            ),
            path?.edges,
        )
        assertEquals(mapOf(0 to SeedKind.DESCRIPTOR, 1 to SeedKind.RESOURCE_LOADER), path?.seedKinds)
        assertEquals("m.Defs", path?.start)
    }

    @Test
    fun `seed edges give the same path on every run`() {
        val candidates = setOf("t.LoaderTest", "t.Other")
        val first = ReverseReach.reach(resourceGraph, listOf(seed("m.Defs")), candidates, seedGraph)
        val second = ReverseReach.reach(resourceGraph, listOf(seed("m.Defs")), candidates, seedGraph)
        assertEquals(first.selected, second.selected)
        for (name in candidates) assertEquals(first.pathTo(name), second.pathTo(name))
    }

    @Test
    fun `without seed edges the resource link is not followed`() {
        val result = ReverseReach.reach(resourceGraph, listOf(seed("m.Defs")), setOf("t.LoaderTest"))
        assertNull(result.pathTo("t.LoaderTest"))
    }

    private fun gone(literals: List<String> = emptyList(), provides: List<ServiceProvision> = emptyList()) =
        SeedFacts("t.T", literals, dynamic = false, loadsResources = false, provides = provides)

    private fun goneGraph(vararg seedFacts: SeedFacts) = SeedGraph.of(seedFacts.toList(), emptyList(), SeedRules.NONE)

    private val goneClasses = graph(facts("t.T"), facts("t.Other"))

    @Test
    fun `a deleted class held as a literal selects the holder`() {
        val result = ReverseReach.reach(goneClasses, listOf(seed("m.Gone")), setOf("t.T", "t.Other"), goneGraph(gone(listOf("m.Gone"))))
        assertEquals(listOf("t.T"), result.selected)
        val path = result.pathTo("t.T")
        assertEquals("m.Gone", path?.start)
        assertEquals(listOf(Edge("t.T", "m.Gone", EdgeKind.REFERENCE)), path?.edges)
        assertEquals(mapOf(0 to SeedKind.CLASS_NAME), path?.seedKinds)
    }

    @Test
    fun `a deleted provider listed in a service file selects the class that provides the service`() {
        val facts = gone(provides = listOf(ServiceProvision("m.Api", listOf("m.GoneImpl"))))
        val classes = graph(facts("m.Api"), facts("t.T", references = listOf("m.Api")), facts("t.Other"))
        val result = ReverseReach.reach(classes, listOf(seed("m.GoneImpl")), setOf("t.T", "t.Other"), goneGraph(facts))
        assertEquals(listOf("t.T"), result.selected)
        assertEquals(mapOf(0 to SeedKind.SERVICE), result.pathTo("t.T")?.seedKinds)
    }

    @Test
    fun `a deleted provider named in a service file selects the class that loads the service through the file`() {
        val services = SeedGraph.of(
            emptyList(),
            listOf(ResourceFacts("META-INF/services/m.Api", listOf("m.GoneImpl"), descriptor = true)),
            SeedRules.NONE,
        )
        val classes = graph(facts("m.Api"), facts("t.T", references = listOf("m.Api")), facts("t.Other"))
        val result = ReverseReach.reach(classes, listOf(seed("m.GoneImpl")), setOf("t.T", "t.Other"), services)
        assertEquals(listOf("t.T"), result.selected)
        val path = result.pathTo("t.T")
        assertEquals("m.GoneImpl", path?.start)
        assertEquals(
            listOf(
                Edge("/META-INF/services/m.Api", "m.GoneImpl", EdgeKind.REFERENCE),
                Edge("m.Api", "/META-INF/services/m.Api", EdgeKind.REFERENCE),
                Edge("t.T", "m.Api", EdgeKind.REFERENCE),
            ),
            path?.edges,
        )
    }

    @Test
    fun `a nested class of a deleted class that a literal names selects the holder`() {
        val result = ReverseReach.reach(goneClasses, listOf(seed("m.Gone")), setOf("t.T", "t.Other"), goneGraph(gone(listOf("m.Gone\$Inner"))))
        assertEquals(listOf("t.T"), result.selected)
        assertEquals("m.Gone\$Inner", result.pathTo("t.T")?.start)
    }

    @Test
    fun `a nested class removed from a class that stays is reached through the literal naming it`() {
        val classes = graph(facts("m.Outer"), facts("t.T"), facts("t.Other"))
        val result = ReverseReach.reach(classes, listOf(seed("m.Outer")), setOf("t.T", "t.Other"), goneGraph(gone(listOf("m.Outer\$Impl"))))
        assertEquals(listOf("t.T"), result.selected)
        assertEquals("m.Outer\$Impl", result.pathTo("t.T")?.start)
    }

    @Test
    fun `a class that stays and a literal that names none of its nested classes select nothing`() {
        val classes = graph(facts("m.Outer"), facts("t.T"), facts("t.Other"))
        val result = ReverseReach.reach(classes, listOf(seed("m.Outer")), setOf("t.T", "t.Other"), goneGraph(gone(listOf("m.Other\$Impl"))))
        assertEquals(emptyList(), result.selected)
    }

    @Test
    fun `a deleted class is skipped without a seed graph`() {
        val result = ReverseReach.reach(goneClasses, listOf(seed("m.Gone")), setOf("t.T", "t.Other"))
        assertEquals(emptyList(), result.selected)
    }

    @Test
    fun `a deleted class gives the same path on every run`() {
        val seedGraph = goneGraph(gone(listOf("m.Gone")))
        val first = ReverseReach.reach(goneClasses, listOf(seed("m.Gone")), setOf("t.T"), seedGraph)
        val second = ReverseReach.reach(goneClasses, listOf(seed("m.Gone")), setOf("t.T"), seedGraph)
        assertEquals(first.pathTo("t.T"), second.pathTo("t.T"))
    }

    @Test
    fun `the walk still stops once every candidate is selected`() {
        val result = ReverseReach.reach(resourceGraph, listOf(seed("m.Defs")), setOf("t.Other"), seedGraph)
        assertEquals(listOf("t.Other"), result.selected)
        assertNull(result.pathToClass("t.LoaderTest"))
    }
}
