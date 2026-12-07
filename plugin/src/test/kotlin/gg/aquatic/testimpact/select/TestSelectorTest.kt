package gg.aquatic.testimpact.select

import gg.aquatic.testimpact.graph.ClassFacts
import gg.aquatic.testimpact.graph.ClassGraphResult
import gg.aquatic.testimpact.graph.ClassProblem
import gg.aquatic.testimpact.graph.ConstantField
import gg.aquatic.testimpact.graph.DependencyGraph
import gg.aquatic.testimpact.graph.EdgeKind
import gg.aquatic.testimpact.graph.ReachScope
import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.seed.SeedFacts
import gg.aquatic.testimpact.seed.SeedInputs
import gg.aquatic.testimpact.seed.SeedKind
import gg.aquatic.testimpact.seed.SeedResult
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.select.internal.EngineCatalog
import gg.aquatic.testimpact.select.internal.FactsBuilder.ABSTRACT
import gg.aquatic.testimpact.select.internal.FactsBuilder.PUBLIC
import gg.aquatic.testimpact.select.internal.FactsBuilder.facts
import gg.aquatic.testimpact.select.internal.FactsBuilder.graph
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TestSelectorTest {

    private val testRoot = Path.of("test-root")
    private val otherRoot = Path.of("other-root")
    private val jupiter = "org.junit.jupiter.engine.JupiterTestEngine"
    private val vintage = "org.junit.vintage.engine.VintageTestEngine"
    private val kotest = "io.kotest.runner.junit.platform.KotestJunitPlatformTestEngine"
    private val jupiterTest = "org.junit.jupiter.api.Test"

    private fun scanner(
        tests: DependencyGraph,
        others: DependencyGraph = graph(),
        testUnreadable: List<UnreadableClass> = emptyList(),
        otherUnreadable: List<UnreadableClass> = emptyList(),
    ): (List<Path>) -> ClassGraphResult = { roots ->
        if (roots == listOf(testRoot)) ClassGraphResult.Known(tests, testUnreadable) else ClassGraphResult.Known(others, otherUnreadable)
    }

    private fun bad(name: String) = UnreadableClass(name, "jar!/${name.replace('.', '/')}.class", "truncated")

    private fun input(
        framework: TestFrameworkKind = TestFrameworkKind.JUNIT_PLATFORM,
        engines: List<String> = listOf(jupiter),
        globals: Set<String> = emptySet(),
    ) = TestTaskInput(":m:test", listOf(testRoot), listOf(otherRoot), framework, engines, globals)

    private fun seedsOf(vararg classes: String) = SeedSet(listOf(Seed("change.kt", classes.toList(), emptyList())))

    private fun unknown(selection: Selection): Selection.Unknown = assertIs<Selection.Unknown>(selection)

    private fun known(selection: Selection): Selection.Known = assertIs<Selection.Known>(selection)

    @Test
    fun `forced seeds are unknown with their own reason`() {
        val forced = SeedSet(emptyList(), Forced(SelectionUnknownReason.CHANGE_NOT_MAPPED, "resource change: a"))
        val result = unknown(TestSelector.select(input(), forced, scanner(graph())))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, result.reason)
        assertEquals("resource change: a", result.detail)
        assertEquals(":m:test", result.taskPath)
    }

    @Test
    fun `testng and other frameworks are unsupported`() {
        for (framework in listOf(TestFrameworkKind.TESTNG, TestFrameworkKind.OTHER)) {
            val result = unknown(TestSelector.select(input(framework), seedsOf("m.Core"), scanner(graph())))
            assertEquals(SelectionUnknownReason.UNSUPPORTED_FRAMEWORK, result.reason)
        }
    }

    @Test
    fun `a platform task without or with an unknown engine is unknown`() {
        val none = unknown(TestSelector.select(input(engines = emptyList()), seedsOf("m.Core"), scanner(graph())))
        assertEquals(SelectionUnknownReason.UNKNOWN_ENGINE, none.reason)
        val other = unknown(TestSelector.select(input(engines = listOf(jupiter, "com.example.FakeEngine")), seedsOf("m.Core"), scanner(graph())))
        assertEquals(SelectionUnknownReason.UNKNOWN_ENGINE, other.reason)
        assertTrue("com.example.FakeEngine" in other.detail)
    }

    @Test
    fun `junit 4 needs no engine`() {
        val tests = graph(facts("t.T", references = listOf("org.junit.Test", "m.Core")))
        val result = known(TestSelector.select(input(TestFrameworkKind.JUNIT4, emptyList()), seedsOf("m.Core"), scanner(tests, graph(facts("m.Core")))))
        assertEquals(listOf("t.T"), result.tests.map { it.className })
    }

    @Test
    fun `jupiter vintage and kotest engines are supported together`() {
        val tests = graph(facts("t.T", references = listOf("m.Core", jupiterTest)), facts("t.U"))
        val others = graph(facts("m.Core"))
        val result = known(
            TestSelector.select(input(engines = listOf(jupiter, vintage, kotest)), seedsOf("m.Core"), scanner(tests, others)),
        )
        assertEquals(listOf("t.T"), result.tests.map { it.className })
        assertEquals(2, result.candidateCount)
        assertEquals(1, result.recognisedCount)
        assertEquals(SelectReason.REACHED, result.tests.single().reason)
        assertTrue(result.tests.single().recognised)
    }

    @Test
    fun `a reached class that no marker recognises is still selected`() {
        val tests = graph(facts("t.Plain", references = listOf("m.Core")))
        val result = known(TestSelector.select(input(), seedsOf("m.Core"), scanner(tests, graph(facts("m.Core")))))
        assertEquals(listOf("t.Plain"), result.tests.map { it.className })
        assertEquals(false, result.tests.single().recognised)
    }

    @Test
    fun `an abstract base in other roots reaches the concrete subclass in the test roots`() {
        val others = graph(facts("m.Base", ABSTRACT or PUBLIC))
        val tests = graph(facts("t.Impl", supertypes = listOf("m.Base")), facts("t.Unrelated"))
        val result = known(TestSelector.select(input(), seedsOf("m.Base"), scanner(tests, others)))
        val selected = result.tests.single()
        assertEquals("t.Impl", selected.className)
        assertEquals(listOf(EdgeKind.SUPERTYPE), selected.path.edges.map { it.kind })
        assertEquals("change.kt", selected.path.origin)
    }

    @Test
    fun `no seeds select nothing`() {
        val result = known(TestSelector.select(input(), SeedSet(emptyList()), scanner(graph(facts("t.T")))))
        assertEquals(emptyList(), result.tests)
        assertEquals(1, result.candidateCount)
    }

    @Test
    fun `an unverified seed unrelated to the graph is dropped`() {
        val tests = graph(facts("t.T", references = listOf("m.Core")))
        val seeds = SeedSet(listOf(Seed("lib/src/test/p/LibTest.kt", listOf("p.LibTest"), listOf("p/LibTest.kt"), true)))
        val result = known(TestSelector.select(input(), seeds, scanner(tests, graph(facts("m.Core")))))
        assertEquals(emptyList(), result.tests)
    }

    @Test
    fun `an unverified seed that the graph knows by source file or class is kept`() {
        val tests = graph(facts("t.T", references = listOf("m.Core")))
        val others = graph(facts("m.Core", sourceFile = "Core.kt"))
        val bySource = SeedSet(listOf(Seed("lib/Core.kt", listOf("m.Core"), listOf("m/Core.kt"), true)))
        assertEquals(listOf("t.T"), known(TestSelector.select(input(), bySource, scanner(tests, others))).tests.map { it.className })
    }

    @Test
    fun `an unverified seed whose source file only exists in a relocated package cannot be mapped`() {
        val others = graph(facts("q.p.Foo", sourceFile = "Foo.kt"))
        val seeds = SeedSet(listOf(Seed("lib/Foo.kt", listOf("p.Foo"), listOf("p/Foo.kt"), true)))
        val result = unknown(TestSelector.select(input(), seeds, scanner(graph(facts("t.T")), others)))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, result.reason)
    }

    @Test
    fun `an unverified seed with only some classes in the graph cannot be mapped`() {
        val others = graph(facts("m.Core"))
        val seeds = SeedSet(listOf(Seed("lib/Core.kt", listOf("m.Core", "m.Gone"), listOf("m/Core.kt"), true)))
        val result = unknown(TestSelector.select(input(), seeds, scanner(graph(facts("t.T")), others)))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, result.reason)
    }

    @Test
    fun `selected tests are sorted by class name`() {
        val tests = graph(
            facts("t.B", references = listOf("m.Core")),
            facts("t.A", references = listOf("m.Core")),
        )
        val result = known(TestSelector.select(input(), seedsOf("m.Core"), scanner(tests, graph(facts("m.Core")))))
        assertEquals(listOf("t.A", "t.B"), result.tests.map { it.className })
    }

    @Test
    fun `a reached global extension selects every test class`() {
        val tests = graph(
            facts("t.Listener", references = listOf("m.Core")),
            facts("t.Direct", references = listOf("m.Core")),
            facts("t.Other"),
        )
        val others = graph(facts("m.Core"))
        val result = known(TestSelector.select(input(globals = setOf("t.Listener")), seedsOf("m.Core"), scanner(tests, others)))
        assertEquals(listOf("t.Direct", "t.Listener", "t.Other"), result.tests.map { it.className })
        assertEquals(SelectReason.GLOBAL, result.tests.single { it.className == "t.Other" }.reason)
        assertEquals("m.Core", result.tests.single { it.className == "t.Other" }.path.start)
    }

    @Test
    fun `a reached kotest project config selects every test class`() {
        val tests = graph(
            facts("t.Config", supertypes = listOf("io.kotest.core.config.AbstractProjectConfig"), references = listOf("m.Core")),
            facts("t.Spec"),
        )
        val result = known(TestSelector.select(input(), seedsOf("m.Core"), scanner(tests, graph(facts("m.Core")))))
        assertEquals(listOf("t.Config", "t.Spec"), result.tests.map { it.className })
    }

    @Test
    fun `a kotest config reached through a base class or a package config selects every test class`() {
        val transitive = graph(
            facts("t.Base", PUBLIC or ABSTRACT, supertypes = listOf("io.kotest.core.config.AbstractProjectConfig")),
            facts("t.Config", supertypes = listOf("t.Base"), references = listOf("m.Core")),
            facts("t.Spec"),
        )
        val viaBase = known(TestSelector.select(input(), seedsOf("m.Core"), scanner(transitive, graph(facts("m.Core")))))
        assertEquals(listOf("t.Config", "t.Spec"), viaBase.tests.map { it.className })

        val pkg = graph(
            facts("t.PkgConfig", supertypes = listOf("io.kotest.core.config.AbstractPackageConfig"), references = listOf("m.Core")),
            facts("t.Spec"),
        )
        val viaPackage = known(TestSelector.select(input(), seedsOf("m.Core"), scanner(pkg, graph(facts("m.Core")))))
        assertEquals(listOf("t.PkgConfig", "t.Spec"), viaPackage.tests.map { it.className })
    }

    @Test
    fun `the launcher interceptor service is a global registration`() {
        assertTrue("org.junit.platform.launcher.LauncherInterceptor" in EngineCatalog.globalServices)
    }

    @Test
    fun `a kotest auto scan class selects every test class`() {
        val tests = graph(
            facts("t.Scanned", references = listOf("io.kotest.core.annotation.AutoScan", "m.Core")),
            facts("t.Spec"),
        )
        val result = known(TestSelector.select(input(), seedsOf("m.Core"), scanner(tests, graph(facts("m.Core")))))
        assertEquals(2, result.tests.size)
    }

    @Test
    fun `an unreached global extension selects nothing extra`() {
        val tests = graph(facts("t.Listener"), facts("t.Spec"))
        val result = known(TestSelector.select(input(globals = setOf("t.Listener")), seedsOf("m.Core"), scanner(tests, graph(facts("m.Core")))))
        assertEquals(emptyList(), result.tests)
    }

    @Test
    fun `a malformed class in a real root is listed and selected as unreadable`() {
        val dir = createTempDirectory("selector")
        try {
            Files.write(dir.resolve("Bad.class"), byteArrayOf(1, 2, 3))
            val input = TestTaskInput(":m:test", listOf(dir), emptyList(), TestFrameworkKind.JUNIT_PLATFORM, listOf(jupiter))
            val result = known(TestSelector.select(input, seedsOf("m.Core")))
            assertEquals(listOf("Bad"), result.unreadable.map { it.name })
            val selected = result.tests.single()
            assertEquals("Bad", selected.className)
            assertEquals(SelectReason.UNREADABLE, selected.reason)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `a corrupt archive in a real root is still graph unknown`() {
        val dir = createTempDirectory("selector")
        try {
            val jar = dir.resolve("broken.jar")
            Files.write(jar, byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
            val input = TestTaskInput(":m:test", listOf(jar), emptyList(), TestFrameworkKind.JUNIT_PLATFORM, listOf(jupiter))
            val result = unknown(TestSelector.select(input, seedsOf("m.Core")))
            assertEquals(SelectionUnknownReason.GRAPH_UNKNOWN, result.reason)
            assertTrue("broken.jar" in result.detail)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `an unreadable test root class is selected by an unrelated change and not recognised`() {
        val tests = graph(facts("t.Ok", references = listOf(jupiterTest)))
        val result = known(
            TestSelector.select(input(), seedsOf("m.Core"), scanner(tests, graph(facts("m.Core")), testUnreadable = listOf(bad("t.Bad")))),
        )
        val selected = result.tests.single()
        assertEquals("t.Bad", selected.className)
        assertEquals(SelectReason.UNREADABLE, selected.reason)
        assertEquals(false, selected.recognised)
        assertEquals("jar!/t/Bad.class", selected.path.origin)
        assertEquals("t.Bad", selected.path.start)
        assertEquals(2, result.candidateCount)
        assertEquals(listOf("t.Bad"), result.unreadable.map { it.name })
    }

    @Test
    fun `an unreadable main class reached by a change selects its dependents from itself`() {
        val tests = graph(
            facts("t.T", references = listOf("x.Bad", jupiterTest)),
            facts("t.Unrelated", references = listOf(jupiterTest)),
        )
        val result = known(
            TestSelector.select(
                input(),
                seedsOf("m.Core"),
                scanner(tests, graph(facts("m.Core")), otherUnreadable = listOf(bad("x.Bad"))),
            ),
        )
        val selected = result.tests.single()
        assertEquals("t.T", selected.className)
        assertEquals(SelectReason.UNREADABLE, selected.reason)
        assertEquals("x.Bad", selected.path.start)
        assertEquals(listOf(EdgeKind.REFERENCE), selected.path.edges.map { it.kind })
        assertEquals(listOf("x.Bad"), result.unreadable.map { it.name })
    }

    @Test
    fun `a test that a real change reaches is not explained by an unreadable class`() {
        val tests = graph(
            facts("t.A", references = listOf("x.Bad", "t.Mid", jupiterTest)),
            facts("t.Mid", references = listOf("m.Core")),
        )
        val result = known(
            TestSelector.select(
                input(),
                seedsOf("m.Core"),
                scanner(tests, graph(facts("m.Core")), otherUnreadable = listOf(bad("x.Bad"))),
            ),
        )
        val selected = result.tests.single { it.className == "t.A" }
        assertEquals(SelectReason.REACHED, selected.reason)
        assertEquals("m.Core", selected.path.start)
        assertEquals(true, selected.recognised)
    }

    @Test
    fun `an unreadable class may be a kotest project config so it selects every test class`() {
        val tests = graph(facts("t.Spec"))
        val unreadable = listOf(bad("t.Cfg"))
        val withKotest = known(
            TestSelector.select(
                input(engines = listOf(kotest)),
                seedsOf("m.Core"),
                scanner(tests, graph(facts("m.Core")), testUnreadable = unreadable),
            ),
        )
        assertEquals(listOf("t.Cfg", "t.Spec"), withKotest.tests.map { it.className })
        assertEquals(SelectReason.GLOBAL, withKotest.tests.single { it.className == "t.Spec" }.reason)

        val withJupiter = known(
            TestSelector.select(
                input(),
                seedsOf("m.Core"),
                scanner(tests, graph(facts("m.Core")), testUnreadable = unreadable),
            ),
        )
        assertEquals(listOf("t.Cfg"), withJupiter.tests.map { it.className })
    }

    @Test
    fun `an unreadable class is only listed when nothing changed`() {
        val tests = graph(facts("t.T", references = listOf("m.Bad")))
        val result = known(
            TestSelector.select(input(), SeedSet(emptyList()), scanner(tests, otherUnreadable = listOf(bad("m.Bad")))),
        )
        assertEquals(emptyList(), result.tests)
        assertEquals(listOf("m.Bad"), result.unreadable.map { it.name })
    }

    @Test
    fun `a change in the package of an unreadable class selects every candidate`() {
        val tests = graph(
            facts("t.T", references = listOf(jupiterTest)),
            facts("t.Unrelated", references = listOf(jupiterTest)),
        )
        val result = known(
            TestSelector.select(
                input(),
                seedsOf("m.Core"),
                scanner(tests, graph(facts("m.Core")), otherUnreadable = listOf(bad("m.Bad"))),
            ),
        )
        assertEquals(listOf("t.T", "t.Unrelated"), result.tests.map { it.className })
        for (test in result.tests) {
            assertEquals(SelectReason.UNREADABLE, test.reason)
            assertEquals("change.kt", test.path.origin)
            assertEquals("m.Bad", test.path.start)
        }
    }

    private fun withConstant(name: String) =
        facts(name).copy(constantFields = listOf(ConstantField("MAX", "I", "8", ReachScope.ALL)))

    private fun foldedSelection(changed: ClassFacts?, otherPackageUnreadable: Boolean = true): Selection.Known {
        val tests = graph(
            facts("t.T", references = listOf(jupiterTest)),
            facts("t.Unrelated", references = listOf(jupiterTest)),
        )
        val others = if (changed == null) graph() else graph(changed)
        val unreadable = if (otherPackageUnreadable) listOf(bad("x.Bad")) else emptyList()
        return known(TestSelector.select(input(), seedsOf("m.Core"), scanner(tests, others, otherUnreadable = unreadable)))
    }

    @Test
    fun `an unreadable class with a changed class that owns a constant selects every candidate`() {
        val result = foldedSelection(withConstant("m.Core"))
        assertEquals(listOf("t.T", "t.Unrelated"), result.tests.map { it.className })
        for (test in result.tests) {
            assertEquals(SelectReason.UNREADABLE, test.reason)
            assertEquals("change.kt", test.path.origin)
            assertEquals("x.Bad", test.path.start)
        }
    }

    @Test
    fun `an unreadable class with a changed class without facts selects every candidate`() {
        val result = foldedSelection(null)
        assertEquals(listOf("t.T", "t.Unrelated"), result.tests.map { it.className })
        assertEquals(setOf(SelectReason.UNREADABLE), result.tests.map { it.reason }.toSet())
    }

    @Test
    fun `an unreadable class with a changed class that owns no constant selects only what it reaches`() {
        assertEquals(emptyList(), foldedSelection(facts("m.Core")).tests)
    }

    @Test
    fun `a changed class that owns a constant selects nothing extra without an unreadable class`() {
        assertEquals(emptyList(), foldedSelection(withConstant("m.Core"), otherPackageUnreadable = false).tests)
    }

    @Test
    fun `a constant owned by a nested class of the changed class counts`() {
        val tests = graph(facts("t.T", references = listOf(jupiterTest)))
        val others = graph(facts("m.Core"), withConstant("m.Core\$Inner").copy(outer = "m.Core"))
        val result = known(TestSelector.select(input(), seedsOf("m.Core"), scanner(tests, others, otherUnreadable = listOf(bad("x.Bad")))))
        assertEquals(listOf("t.T"), result.tests.map { it.className })
        assertEquals(SelectReason.UNREADABLE, result.tests.single().reason)
    }

    @Test
    fun `an unverified seed whose class is unreadable is not dropped`() {
        val tests = graph(facts("t.T", references = listOf("m.Bad", jupiterTest)))
        val seeds = SeedSet(listOf(Seed("lib/m/Bad.kt", listOf("m.Bad"), listOf("m/Bad.kt"), true)))
        val result = known(TestSelector.select(input(), seeds, scanner(tests, otherUnreadable = listOf(bad("m.Bad")))))
        assertEquals(listOf("t.T"), result.tests.map { it.className })
    }

    @Test
    fun `a deleted class named by a literal in the test class selects that test`() {
        val tests = graph(facts("t.T", references = listOf(jupiterTest)), facts("t.Other", references = listOf(jupiterTest)))
        val seedScan = { _: List<Path> ->
            SeedResult.Known(SeedInputs(listOf(SeedFacts("t.T", listOf("m.Gone"), dynamic = false, loadsResources = false, provides = emptyList())), emptyList()))
        }
        val result = known(TestSelector.select(input(), seedsOf("m.Gone"), scanner(tests), SeedRules.NONE, seedScan))
        val selected = result.tests.single()
        assertEquals("t.T", selected.className)
        assertEquals("m.Gone", selected.path.start)
        assertEquals(setOf(SeedKind.CLASS_NAME), selected.path.seedKinds.values.toSet())
    }

    @Test
    fun `a nested class removed from a class that stays selects only the test naming it`() {
        val tests = graph(facts("t.T", references = listOf(jupiterTest)), facts("t.Other", references = listOf(jupiterTest)))
        val seedScan = { _: List<Path> ->
            SeedResult.Known(SeedInputs(listOf(SeedFacts("t.T", listOf("m.Outer\$Impl"), dynamic = false, loadsResources = false, provides = emptyList())), emptyList()))
        }
        val result = known(TestSelector.select(input(), seedsOf("m.Outer"), scanner(tests, graph(facts("m.Outer"))), SeedRules.NONE, seedScan))
        val selected = result.tests.single()
        assertEquals("t.T", selected.className)
        assertEquals("m.Outer\$Impl", selected.path.start)
    }

    @Test
    fun `a deleted class that no test names selects nothing`() {
        val tests = graph(facts("t.T", references = listOf(jupiterTest)))
        val seedScan = { _: List<Path> -> SeedResult.Known(SeedInputs(emptyList(), emptyList())) }
        val result = known(TestSelector.select(input(), seedsOf("m.Gone"), scanner(tests), SeedRules.NONE, seedScan))
        assertEquals(emptyList(), result.tests)
    }

    private fun namingGone() = { _: List<Path> ->
        SeedResult.Known(SeedInputs(listOf(SeedFacts("t.T", listOf("m.B"), dynamic = false, loadsResources = false, provides = emptyList())), emptyList()))
    }

    private fun selectUnverified(seed: Seed): Selection {
        val tests = graph(facts("t.T", references = listOf(jupiterTest)))
        return TestSelector.select(input(), SeedSet(listOf(seed)), scanner(tests, graph(facts("m.Core"))), SeedRules.NONE, namingGone())
    }

    @Test
    fun `an unverified seed that removes a class still selects the tests naming it`() {
        val seed = Seed("lib/m/A.kt", listOf("m.A", "m.B"), listOf("m/A.kt"), true, removed = listOf("m.B"))
        val selected = known(selectUnverified(seed)).tests.single()
        assertEquals("t.T", selected.className)
        assertEquals("m.B", selected.path.start)
    }

    @Test
    fun `an unverified unrelated seed without removed classes selects nothing`() {
        val seed = Seed("lib/m/A.kt", listOf("m.A", "m.B"), listOf("m/A.kt"), true)
        assertEquals(emptyList(), known(selectUnverified(seed)).tests)
    }

    @Test
    fun `an unverified related seed that removes a class stays change-not-mapped`() {
        val seed = Seed("lib/m/Core.kt", listOf("m.Core", "m.B"), listOf("m/Core.kt"), true, removed = listOf("m.B"))
        assertEquals(SelectionUnknownReason.CHANGE_NOT_MAPPED, unknown(selectUnverified(seed)).reason)
    }

    @Test
    fun `a pure delete off the classpath and a modification removing the same class select the same tests`() {
        val deleted = Seed("lib/m/B.kt", listOf("m.B"), listOf("m/B.kt"), false, removed = listOf("m.B"))
        val modified = Seed("lib/m/A.kt", listOf("m.A", "m.B"), listOf("m/A.kt"), true, removed = listOf("m.B"))
        assertEquals(
            known(selectUnverified(deleted)).tests.map { it.className },
            known(selectUnverified(modified)).tests.map { it.className },
        )
    }

    @Test
    fun `problem detail is capped at twenty entries`() {
        val problems = (1..25).map { ClassProblem("loc$it", "bad") }
        val result = unknown(TestSelector.select(input(), seedsOf("m.Core")) { ClassGraphResult.Unknown(problems) })
        assertEquals(SelectionUnknownReason.GRAPH_UNKNOWN, result.reason)
        assertTrue("loc20: bad" in result.detail)
        assertTrue("loc21" !in result.detail)
        assertTrue(result.detail.endsWith("and 30 more"))
    }

    @Test
    fun `a throwing scanner is an analysis error`() {
        val result = unknown(TestSelector.select(input(), seedsOf("m.Core")) { error("disk gone") })
        assertEquals(SelectionUnknownReason.ANALYSIS_ERROR, result.reason)
        assertTrue("disk gone" in result.detail)
    }

    @Test
    fun `errors are not swallowed`() {
        assertFailsWith<AssertionError> {
            TestSelector.select(input(), seedsOf("m.Core")) { throw AssertionError("fatal") }
        }
    }

    @Test
    fun `identical inputs give identical results`() {
        val tests = graph(
            facts("t.B", references = listOf("m.Core")),
            facts("t.A", references = listOf("m.Core")),
        )
        val others = graph(facts("m.Core"))
        val first = TestSelector.select(input(), seedsOf("m.Core"), scanner(tests, others))
        val second = TestSelector.select(input(), seedsOf("m.Core"), scanner(tests, others))
        assertEquals(first, second)
    }
}
