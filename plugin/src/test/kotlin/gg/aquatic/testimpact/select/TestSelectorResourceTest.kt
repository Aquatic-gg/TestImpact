package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.seed.ResourceFacts
import gg.aquatic.testimpact.seed.SeedFixtures
import gg.aquatic.testimpact.seed.SeedFixtures.name
import gg.aquatic.testimpact.seed.SeedInputs
import gg.aquatic.testimpact.seed.SeedKind
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.select.internal.FactsBuilder.graph
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TestSelectorResourceTest {

    private val testRoot = Path.of("test-root")
    private val otherRoot = Path.of("other-root")
    private val input = TestTaskInput(
        ":m:test",
        listOf(testRoot),
        listOf(otherRoot),
        TestFrameworkKind.JUNIT_PLATFORM,
        listOf("org.junit.jupiter.engine.JupiterTestEngine"),
        emptySet(),
    )
    private val scan: (List<Path>) -> ClassGraphResult =
        { roots -> ClassGraphResult.Known(if (roots == listOf(testRoot)) SeedFixtures.classGraph else graph()) }

    private val res = "gg/aquatic/testimpact/seed/fixture/res"
    private val extra = listOf(
        "static.txt",
        "plugin.yml",
        "META-INF/services/x.Y",
        "db/migration/V1__init.sql",
        "other/dir/static.txt",
        "$res/dynamic.txt",
    ).map { ResourceFacts(it, emptyList(), false) }

    private fun select(vararg paths: String): Selection {
        val seeds = SeedSet(listOf(Seed("change.txt", emptyList(), emptyList(), resources = paths.toList())))
        val inputs = SeedInputs(SeedFixtures.inputs.classes, SeedFixtures.inputs.resources + extra)
        return TestSelector.select(input, seeds, scan, SeedRules.NONE) { SeedResult.Known(inputs) }
    }

    private fun unmapped(vararg paths: String): Selection.Unknown {
        val unknown = assertIs<Selection.Unknown>(select(*paths))
        assertEquals(SelectionUnknownReason.RESOURCE_NOT_MAPPED, unknown.reason)
        assertContains(unknown.detail, "change.txt")
        return unknown
    }

    @Test
    fun `a resource read by a holder in its package selects the test of the holder`() {
        val known = assertIs<Selection.Known>(select("$res/static.txt"))
        val selected = assertNotNull(known.tests.singleOrNull { it.className == name("res.StaticLoaderCheck") })
        assertEquals(SelectReason.REACHED, selected.reason)
        assertContains(selected.path.seedKinds.values, SeedKind.RESOURCE_NAME)
        assertEquals("/$res/static.txt", selected.path.start)
        assertTrue(known.tests.size < known.candidateCount, "the selection must be narrower than every candidate")
    }

    @Test
    fun `a windows path selects like a slash path`() {
        val known = assertIs<Selection.Known>(select("gg\\aquatic\\testimpact\\seed\\fixture\\res\\static.txt"))
        assertNotNull(known.tests.singleOrNull { it.className == name("res.StaticLoaderCheck") })
    }

    @Test
    fun `a resource without an entry on the roots runs in full`() {
        assertContains(unmapped("$res/missing.txt").detail, "no entry")
    }

    @Test
    fun `a renamed or deleted resource runs in full when one side has no entry`() {
        unmapped("$res/static.txt", "$res/old-name.txt")
    }

    @Test
    fun `a root level resource runs in full even when a class names it`() {
        assertContains(unmapped("static.txt").detail, "package")
        unmapped("plugin.yml")
    }

    @Test
    fun `library conventions outside a package run in full`() {
        unmapped("META-INF/services/x.Y")
        unmapped("db/migration/V1__init.sql")
    }

    @Test
    fun `a directory that is no package of a scanned class runs in full`() {
        unmapped("other/dir/static.txt")
    }

    @Test
    fun `a resource only a computed loader may read runs in full`() {
        assertContains(unmapped("$res/dynamic.txt").detail, "no known reader")
    }

    @Test
    fun `a resource nobody names runs in full although loaders exist`() {
        assertContains(unmapped("$res/orphan.txt").detail, "no known reader")
    }

    @Test
    fun `a failing guard on any resource of the seed runs in full`() {
        unmapped("$res/static.txt", "$res/missing.txt")
    }
}
