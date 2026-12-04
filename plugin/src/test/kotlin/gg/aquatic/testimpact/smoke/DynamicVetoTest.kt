package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.smoke.SmokeFixtures.name
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DynamicVetoTest {

    @TempDir
    lateinit var directory: Path

    private val universe by lazy { SmokeFixtures.universe(directory) }
    private val graph by lazy { SmokeFixtures.graph(universe) }
    private val inputs by lazy { SmokeFixtures.inputs(universe) }

    private fun find(root: String, rules: SeedRules = SeedRules.NONE): DynamicHit? =
        DynamicVeto.find(graph, inputs, rules, listOf(name(root)), emptySet())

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
    fun `a constant class name still vetoes because the facts do not say what is loaded`() {
        assertNotNull(find("dyn.ConstMain"))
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

    @Test
    fun `a class file that cannot be read is a veto when a root reaches it`() {
        val missing = name("lib.Unreadable")
        val hit = assertNotNull(DynamicVeto.find(graph, inputs, SeedRules.NONE, listOf(missing), setOf(missing)))
        assertEquals(listOf(missing), hit.chain)
        assertNull(DynamicVeto.find(graph, inputs, SeedRules.NONE, listOf(name("app.Main")), setOf(missing)))
    }
}
