package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.smoke.SmokeFixtures.name
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DynamicVetoTest {

    @TempDir
    lateinit var directory: Path

    private val universe by lazy { SmokeFixtures.universe(directory) }
    private val graph by lazy { SmokeFixtures.graph(universe) }
    private val inputs by lazy { SmokeFixtures.inputs(universe) }

    private fun hits(root: String, rules: SeedRules = SeedRules.NONE): List<DynamicHit> =
        DynamicVeto.find(graph, inputs, rules, listOf(name(root)), emptySet())

    private fun find(root: String, rules: SeedRules = SeedRules.NONE): DynamicHit? = hits(root, rules).lastOrNull()

    @Test
    fun `every way of loading by name below a root is a veto`() {
        val roots = mapOf(
            "dyn.DynMain" to "dyn.Loader",
            "dyn.ServiceMain" to "dyn.ServiceMain",
            "dyn.LookupMain" to "dyn.LookupMain",
            "dyn.LoaderMain" to "dyn.CustomLoader",
        )
        for ((root, loader) in roots) {
            val hit = assertNotNull(find(root), "$root reaches a class that loads by name")
            assertEquals(name(loader), hit.className, root)
            assertEquals(name(root), hit.chain.first())
            assertEquals(name(loader), hit.chain.last())
        }
    }

    @Test
    fun `a load by constant name is scoped to its own package and the packages its constants name`() {
        val hit = assertNotNull(find("dyn.ConstMain"))
        assertEquals(name("dyn.ConstMain"), hit.className)
        val scope = assertIs<DynamicScope.Packages>(hit.scope)
        assertEquals(setOf(name("dyn")), scope.names)
        assertTrue(scope.covers(name("dyn")))
        assertTrue(scope.covers(name("dyn.sub")))
        assertFalse(scope.covers(name("lib")))
        assertFalse(scope.covers(name("dynamic")))
    }

    @Test
    fun `a constant name loaded through a class loader from a call and instantiated is scoped to the named package`() {
        val hit = assertNotNull(find("dyn.DriverMain"))
        assertEquals(name("dyn.DriverMain"), hit.className)
        val scope = assertIs<DynamicScope.Packages>(hit.scope)
        assertEquals(setOf(name("dyn"), name("drv")), scope.names)
        assertFalse(scope.covers(name("app")))
        assertFalse(scope.covers(name("lib")))
        assertContains(hit.describe(), "scope packages ${name("drv")}, ${name("dyn")}) via ${name("dyn.DriverMain")}")
    }

    @Test
    fun `the scope in the description is bounded and names the default package`() {
        assertEquals("all", DynamicScope.All.describe())
        assertEquals("packages (default package), a.b", DynamicScope.Packages(setOf("a.b", "")).describe())
        val many = DynamicScope.Packages((1..7).map { "p$it" }.toSet())
        assertEquals("packages p1, p2, p3, p4, p5 and 2 more", many.describe())
    }

    @Test
    fun `a load by a computed name, a service load, a lookup and a class loader are scoped to every class`() {
        for (root in listOf("dyn.DynMain", "dyn.ServiceMain", "dyn.LookupMain", "dyn.LoaderMain")) {
            val hit = assertNotNull(find(root), root)
            assertEquals(DynamicScope.All, hit.scope, root)
        }
    }

    @Test
    fun `a listed dynamic package and an unreadable class are scoped to every class`() {
        val marked = assertNotNull(find("dyn.ConstMain", SeedRules.of(listOf(name("dyn")), emptyList())))
        assertEquals(DynamicScope.All, marked.scope)
        val missing = name("lib.Unreadable")
        val hit = DynamicVeto.find(graph, inputs, SeedRules.NONE, listOf(missing), setOf(missing)).single()
        assertEquals(DynamicScope.All, hit.scope)
    }

    @Test
    fun `the same call that no root reaches does not veto`() {
        assertContains(SmokeFixtures.classNames, name("dyn.Quiet"))
        assertNull(find("app.Main"))
        assertNull(find("dyn.Island"))
    }

    @Test
    fun `a root that is itself dynamic is a hit with a chain of one`() {
        val hit = assertNotNull(find("dyn.Quiet"))
        assertEquals(listOf(name("dyn.Quiet")), hit.chain)
    }

    @Test
    fun `a listed dynamic package vetoes the classes of that package`() {
        val rules = SeedRules.of(listOf(name("app")), emptyList())
        val hit = assertNotNull(find("app.Main", rules))
        assertEquals(name("app.Main"), hit.className)
    }

    private fun findWith(root: String, loaders: Set<String>, rules: SeedRules = SeedRules.NONE): DynamicHit? =
        DynamicVeto.find(graph, inputs, rules, listOf(name(root)), emptySet(), loaders.map(::name).toSet()).lastOrNull()

    @Test
    fun `a loader class of a plugin with a named nested root does not veto, by reflection or as a class loader`() {
        assertNull(findWith("dyn.DynMain", setOf("dyn.Loader")))
        assertNull(findWith("dyn.LoaderMain", setOf("dyn.CustomLoader")))
    }

    @Test
    fun `a class that is no loader class still vetoes beside the exempt ones`() {
        val hit = assertNotNull(findWith("dyn.ServiceMain", setOf("dyn.Loader")))
        assertEquals(name("dyn.ServiceMain"), hit.className)
    }

    @Test
    fun `a listed dynamic package vetoes a loader class`() {
        val rules = SeedRules.of(listOf(name("dyn")), emptyList())
        val hit = assertNotNull(findWith("dyn.DynMain", setOf("dyn.Loader"), rules))
        assertEquals(name("dyn.DynMain"), hit.className)
    }

    @Test
    fun `an unreadable loader class still vetoes`() {
        val loader = name("dyn.Loader")
        val hit = DynamicVeto.find(graph, inputs, SeedRules.NONE, listOf(name("dyn.DynMain")), setOf(loader), setOf(loader)).last()
        assertEquals(loader, hit.className)
    }

    @Test
    fun `a class file that cannot be read is a veto when a root reaches it`() {
        val missing = name("lib.Unreadable")
        val hit = DynamicVeto.find(graph, inputs, SeedRules.NONE, listOf(missing), setOf(missing)).single()
        assertEquals(listOf(missing), hit.chain)
        assertTrue(DynamicVeto.find(graph, inputs, SeedRules.NONE, listOf(name("app.Main")), setOf(missing)).isEmpty())
    }
}
