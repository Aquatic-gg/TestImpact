package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.change.UnknownReason
import gg.aquatic.testimpact.gradle.CachedEntry
import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome
import gg.aquatic.testimpact.gradle.internal.ResultCacheOutcome
import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.select.Selection
import gg.aquatic.testimpact.select.SelectionUnknownReason
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReportTextTest {

    private fun build(detection: ChangeDetection, selections: List<Selection>) =
        ReportFixtures.report(selections, detection, detectionMs = 3, selectionMs = mapOf(":c:test" to 12L))

    @Test
    fun `known changes with a selected and a full task`() {
        val report = build(
            ReportFixtures.changedCore(),
            listOf(
                ReportFixtures.known(":c:test", listOf(ReportFixtures.reachedTest(), ReportFixtures.globalTest()), candidates = 2),
                Selection.Unknown(":f:test", SelectionUnknownReason.UNKNOWN_ENGINE, "f.FakeEngine"),
            ),
        )

        val expected = """
            base main 0123456 merge-base fedcba9: 1 changed files
              a/src/main/java/a/Core.java
            :c:test selected 2 of 2 test classes (2 recognised) in 12 ms
              c.ServiceTest <- a/src/main/java/a/Core.java: a.Core <-REFERENCE- c.Service <-REFERENCE- c.ServiceTest${'$'}Inner
              c.OtherTest <- a/src/main/java/a/Core.java: a.Core <-SUPERTYPE- c.Ext (a reached class registers a global extension: c.Ext; not recognised as a test class)
              red memory: none
            :f:test full run: a JUnit Platform engine is missing or not supported (UNKNOWN_ENGINE): f.FakeEngine
              red memory: none
            analysis 15 ms (detection 3 ms, selection 12 ms)
        """.trimIndent() + "\n"
        assertEquals(expected, ReportText.render(report))
    }

    @Test
    fun `unknown changes name the reason and detail`() {
        val unknown = Selection.Unknown(":c:test", SelectionUnknownReason.ANALYSIS_ERROR, "HEAD is detached")
        val report = build(ChangeDetection.Unknown(UnknownReason.DETACHED_HEAD, "HEAD is detached"), listOf(unknown))

        assertEquals(
            "changes unknown: DETACHED_HEAD: HEAD is detached\n" +
                ":c:test full run: the analysis failed (ANALYSIS_ERROR): HEAD is detached\n" +
                "  red memory: none\n" +
                "analysis 15 ms (detection 3 ms, selection 12 ms)\n",
            ReportText.render(report),
        )
    }

    @Test
    fun `changed files are capped at fifty`() {
        val files = (1..53).map {
            val snapshot = FileSnapshot("f/%03d.txt".format(it), FileKind.OTHER)
            ChangedFile(ChangeStatus.MODIFIED, snapshot, snapshot)
        }
        val detection = ChangeDetection.Known("main", "a".repeat(40), "b".repeat(40), files)

        val lines = ReportText.render(build(detection, listOf(ReportFixtures.known(":c:test", emptyList())))).lines()

        assertEquals("base main aaaaaaa merge-base bbbbbbb: 53 changed files", lines.first())
        assertEquals(50, lines.count { it.startsWith("  f/") })
        assertTrue("  and 3 more" in lines)
    }

    @Test
    fun `details with line breaks stay on one line`() {
        val report = build(
            ReportFixtures.changedCore(),
            listOf(Selection.Unknown(":c:test", SelectionUnknownReason.ANALYSIS_ERROR, "first\nsecond\r\nthird")),
        )

        assertTrue(":c:test full run: the analysis failed (ANALYSIS_ERROR): first second  third" in ReportText.render(report).lines())
    }

    private fun memory(
        state: RedMemory.MemoryState = RedMemory.MemoryState.KNOWN,
        fullRunRequired: Boolean = true,
        unknownFailure: Boolean = false,
        phase: String? = "quick",
        result: String? = "red",
        verdict: Boolean = false,
        red: List<String> = emptyList(),
    ) = RedMemory(state, fullRunRequired, unknownFailure, phase, result, verdict, red)

    @Test
    fun `red memory lines of every form`() {
        assertEquals("red memory: none", ReportText.memoryLine(RedMemory.NONE))
        assertEquals(
            "red memory: damaged, a full run is owed, no verdict",
            ReportText.memoryLine(memory(RedMemory.MemoryState.DAMAGED, phase = null, result = null)),
        )
        assertEquals(
            "red memory: full run required, last quick red, red: a.ATest, b.BTest",
            ReportText.memoryLine(memory(red = listOf("a.ATest", "b.BTest"))),
        )
        assertEquals(
            "red memory: full run required, last full red, unknown failure",
            ReportText.memoryLine(memory(phase = "full", unknownFailure = true)),
        )
        assertEquals(
            "red memory: verdict green (last full run green, nothing owed)",
            ReportText.memoryLine(memory(fullRunRequired = false, phase = "full", result = "green", verdict = true)),
        )
        assertEquals(
            "red memory: no full run owed, last partial running",
            ReportText.memoryLine(memory(fullRunRequired = false, phase = "partial", result = "running")),
        )
    }

    @Test
    fun `unreadable classes are capped at twenty and an unreadable test says why it was selected`() {
        val unreadable = (1..23).map { UnreadableClass("c.B%02d".format(it), "c/B%02d.class".format(it), "truncated") }
        val report = build(
            ReportFixtures.changedCore(),
            listOf(ReportFixtures.known(":c:test", listOf(ReportFixtures.unreadableTest()), unreadable = unreadable)),
        )

        val text = ReportText.render(report)

        assertEquals(20, text.lines().count { it.startsWith("  unreadable class file ") })
        assertTrue("  unreadable class file c.B01 at c/B01.class: truncated" in text)
        assertTrue("c.B21" !in text)
        assertTrue("  and 3 more unreadable class files" in text)
        assertTrue("a class file that cannot be read may depend on the change: c.Broken" in text)
    }

    private fun incremental(
        state: String,
        reason: String? = null,
        id: String? = null,
        delta: List<String> = emptyList(),
        git: Int? = null,
    ) = ImpactReport.Incremental(state, reason, id, id?.let { "2026-01-01T00:00:00Z" }, delta, git)

    @Test
    fun `incremental lines of every form`() {
        assertEquals(
            "incremental: compared with snapshot 0123456789ab of 2026-01-01T00:00:00Z: 1 of 5 changed files differ, " +
                "the git diff would select 3",
            ReportText.incrementalLine(incremental("used", id = "0123456789ab", delta = listOf("a/Core.java"), git = 3), 5),
        )
        assertEquals(
            "incremental: compared with snapshot 0123456789ab of 2026-01-01T00:00:00Z: 0 changed files differ",
            ReportText.incrementalLine(incremental("used", id = "0123456789ab"), null),
        )
        assertEquals(
            "incremental: snapshot 0123456789ab not used (filter), measured from the git base",
            ReportText.incrementalLine(incremental("ignored", "filter", "0123456789ab"), 5),
        )
        assertEquals(
            "incremental: no snapshot, measured from the git base",
            ReportText.incrementalLine(incremental("none"), 5),
        )
    }

    @Test
    fun `the incremental line follows the red memory of its task and is absent when off`() {
        val used = IncrementalOutcome(
            IncrementalOutcome.State.USED, snapshotId = "0123456789ab", writtenAt = "2026-01-01T00:00:00Z",
            delta = listOf("a/src/main/java/a/Core.java"), gitDiffSelected = 2,
        )
        val selections = listOf(ReportFixtures.known(":a:test", emptyList()), ReportFixtures.known(":b:test", emptyList()))

        val lines = ReportText.render(ReportFixtures.report(selections, incremental = mapOf(":a:test" to used))).lines()

        val first = lines.indexOf("  red memory: none")
        assertEquals(
            "  incremental: compared with snapshot 0123456789ab of 2026-01-01T00:00:00Z: 1 of 1 changed files differ, " +
                "the git diff would select 2",
            lines[first + 1],
        )
        assertEquals(1, lines.count { it.startsWith("  incremental:") })
    }

    @Test
    fun `result cache lines of every form`() {
        val reused = (1..3).map { ImpactReport.Reused("a.T$it", "run-$it", "2026-01-01T00:00:00Z", 3) }
        assertEquals(
            "result cache: 3 reused, 2 not passed often enough, 1 failed lately, 5 not cacheable (dynamic: 1, nondeterministic: 4)",
            ReportText.resultCacheLine(ImpactReport.ResultCache("reused", null, reused, linkedMapOf("dynamic" to 1, "nondeterministic" to 4), 1, 2)),
        )
        assertEquals(
            "result cache: 0 reused",
            ReportText.resultCacheLine(ImpactReport.ResultCache("none", null, emptyList(), emptyMap(), 0, 0)),
        )
        assertEquals(
            "result cache: not used (mode is not auto)",
            ReportText.resultCacheLine(ImpactReport.ResultCache("refused", "mode is not auto", emptyList(), emptyMap(), 0, 0)),
        )
        assertEquals(
            "reused a.T1: passed in 3 builds, last build run-1 at 2026-01-01T00:00:00Z",
            ReportText.reusedLine(reused.first()),
        )
    }

    @Test
    fun `the result cache line follows the incremental line, lists reused classes capped at twenty and is absent when off`() {
        val cached = (1..22).map { CachedEntry("a.T%02d".format(it), "run", Instant.EPOCH, 3) }
        val selections = listOf(ReportFixtures.known(":a:test", emptyList()), ReportFixtures.known(":b:test", emptyList()))

        val lines = ReportText.render(
            ReportFixtures.report(
                selections,
                resultCache = mapOf(":a:test" to ResultCacheOutcome(22)),
                cached = mapOf(":a:test" to cached),
            ),
        ).lines()

        val first = lines.indexOf("  red memory: none")
        assertEquals("  result cache: 22 reused", lines[first + 1])
        assertEquals(20, lines.count { it.startsWith("    reused a.T") })
        assertTrue("    and 2 more" in lines)
        assertEquals(1, lines.count { it.startsWith("  result cache:") })
    }

    @Test
    fun `the tainting line names the class, its groups and apis, the count and the trust hint`() {
        val cache = ImpactReport.ResultCache(
            "none", null, emptyList(), mapOf("nondeterministic" to 3), 0, 0,
            listOf(
                ImpactReport.Tainting("p.Clocked", "nondeterministic", listOf("clock", "random"), listOf("a.B.now", "c.D.next"), 3),
                ImpactReport.Tainting("p.Reflect", "dynamic", emptyList(), emptyList(), 1),
            ),
        )

        assertEquals(
            "tainted by: p.Clocked (clock: a.B.now; random: c.D.next) 3, p.Reflect (dynamic) 1; " +
                "vouch for a class with resultCacheTrust if its result never depends on it",
            ReportText.taintingLine(cache),
        )
    }

    @Test
    fun `no taints no tainting line`() {
        assertNull(ReportText.taintingLine(ImpactReport.ResultCache("none", null, emptyList(), emptyMap(), 0, 0)))
    }

    @Test
    fun `red classes are capped at fifty`() {
        val red = (1..53).map { "a.T%03d".format(it) }
        val line = ReportText.memoryLine(memory(red = red))

        assertTrue(line.endsWith("a.T050 and 3 more"), line)
        assertTrue("a.T051" !in line)
    }
}
