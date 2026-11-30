package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.select.Selection
import gg.aquatic.testimpact.select.SelectionUnknownReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ExplainTest {

    private val report = ReportFixtures.report(
        listOf(
            ReportFixtures.known(":c:test", listOf(ReportFixtures.reachedTest())),
            ReportFixtures.known(":c:integrationTest", emptyList()),
            Selection.Unknown(":c:slowTest", SelectionUnknownReason.GRAPH_UNKNOWN, "x.jar: unreadable"),
        ),
        detectionMs = 1,
    )

    @Test
    fun `selected full and not selected per task`() {
        val lines = Explain.explain(report, "c.ServiceTest")

        assertEquals("explain c.ServiceTest in :c", lines[0])
        assertEquals(
            ":c:integrationTest: not selected: no changed file reaches it, or it is not a test class of :c:integrationTest",
            lines[1],
        )
        assertEquals(
            ":c:slowTest: full run, so c.ServiceTest runs: a changed source file or a class file could not be read into the class graph (NO_INDEX): x.jar: unreadable",
            lines[2],
        )
        assertEquals(
            ":c:test: selected: c.ServiceTest <- a/src/main/java/a/Core.java: " +
                "a.Core <-REFERENCE- c.Service <-REFERENCE- c.ServiceTest\$Inner",
            lines[3],
        )
    }

    @Test
    fun `a nested class is explained by its top level class`() {
        val lines = Explain.explain(report, "c.ServiceTest\$Inner")

        assertTrue("top-level class c.ServiceTest" in lines[0])
        assertTrue(lines.any { it.startsWith(":c:test: selected: c.ServiceTest <-") })
    }

    @Test
    fun `a project without test tasks says so`() {
        val empty = report.copy(tasks = emptyList())

        assertEquals(listOf("explain c.Foo in :c", ":c has no Test tasks"), Explain.explain(empty, "c.Foo"))
    }

    @Test
    fun `refused names name the option`() {
        val refused = listOf(
            "", "x".repeat(513), "a..b", ".a", "a.", "a;b", "a/b", "a[b", "a\nb", " a", "a ", "a\tb", "a(b)\nc",
            "a\u2028b", "a\u0000b",
        )
        for (name in refused) {
            val failure = assertFailsWith<IllegalArgumentException>("name <$name>") { Explain.validate(name) }
            assertTrue("--explain" in failure.message.orEmpty())
        }
    }

    @Test
    fun `an unreadable test is explained with the reason and a generated name is accepted`() {
        val generated = "core.ResultTest\$ok() keeps (its) value\$1"
        val unreadable = ReportFixtures.known(
            ":c:test",
            listOf(ReportFixtures.unreadableTest()),
            unreadable = listOf(UnreadableClass(generated, "core/ResultTest.class", "truncated")),
        )
        val withUnreadable = ReportFixtures.report(listOf(unreadable), detectionMs = 1)

        val selected = Explain.explain(withUnreadable, "c.BrokenTest")
        val named = Explain.explain(withUnreadable, generated)

        assertTrue("a class file that cannot be read may depend on the change: c.Broken" in selected[1], selected[1])
        assertEquals("core.ResultTest", named[0].substringAfter("top-level class "))
        assertTrue(named[0].startsWith("explain $generated in :c"), named[0])
        assertEquals(
            ":c:test: not selected: no changed file reaches it; its class file cannot be read, see the unreadable list of :c:test",
            named[1],
        )
    }

    @Test
    fun `accepted names`() {
        val names = listOf(
            "A", "a.b.C", "a.b.C\$D", "_a.\$b", "pkg.Tëst", "a.B\$x() says (y) z\$1", "x".repeat(512),
            "1a", "-x", "a.b-c.D", "a.B\$x, y -> z", "a.B\$x<T>", "a.B\$'quoted'",
        )
        for (name in names) {
            assertEquals(name, Explain.validate(name))
        }
    }
}
