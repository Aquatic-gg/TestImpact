package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.change.UnknownReason
import gg.aquatic.testimpact.durations.AlwaysRunCost
import gg.aquatic.testimpact.durations.AlwaysRunEntry
import gg.aquatic.testimpact.durations.LongPole
import gg.aquatic.testimpact.durations.Spread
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
              durations: none
            :f:test full run: a JUnit Platform engine is missing or not supported (UNKNOWN_ENGINE): f.FakeEngine
              red memory: none
              durations: none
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
                "  durations: none\n" +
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
        quickNotRun: Int? = null,
    ) = RedMemory(state, fullRunRequired, unknownFailure, phase, result, verdict, red, quickNotRun)

    @Test
    fun `duration lines of every form`() {
        assertEquals(listOf("durations: none"), ReportText.durationLines(ImpactReport.RunDurations.NONE))
        assertEquals(
            listOf("durations: damaged, ignored"),
            ReportText.durationLines(ImpactReport.RunDurations(ImpactReport.DurationState.DAMAGED, true, emptyList(), emptyList())),
        )
        val known = ImpactReport.RunDurations(
            ImpactReport.DurationState.KNOWN,
            true,
            listOf("a.Fast", "b.Slow"),
            listOf(ImpactReport.Slowest("b.Slow", 5123, "green"), ImpactReport.Slowest("a.Fast", 7, "green")),
        )
        assertEquals(
            listOf("run order: a.Fast, b.Slow", "slowest: b.Slow 5123 ms, a.Fast 7 ms"),
            ReportText.durationLines(known),
        )
        assertEquals(
            listOf("slowest: b.Slow 5123 ms, a.Fast 7 ms"),
            ReportText.durationLines(known.copy(ordering = false, order = emptyList())),
        )
    }

    @Test
    fun `long pole, always run cost and spread lines of a dominant class`() {
        val known = ImpactReport.RunDurations(
            ImpactReport.DurationState.KNOWN,
            false,
            emptyList(),
            listOf(ImpactReport.Slowest("c.Slow", 7100, "green")),
            longPole = LongPole("c.Slow", 7100, 10000, 71),
            alwaysRun = AlwaysRunCost(150, listOf(AlwaysRunEntry("c.A", 100, 3), AlwaysRunEntry("c.B", 50, 1))),
            spread = listOf(Spread("c.Slow", 2000, 7100, 3)),
        )

        assertEquals(
            listOf(
                "slowest: c.Slow 7100 ms",
                "long pole: c.Slow 7100 ms = 71% of 10000 ms",
                "alwaysRun: 150 ms per run (c.A 100 ms, 3 runs, c.B 50 ms, 1 runs)",
                "spread: c.Slow 2000..7100 ms over 3 runs",
            ),
            ReportText.durationLines(known),
        )
        assertEquals(listOf("durations: none"), ReportText.durationLines(ImpactReport.RunDurations.NONE))
    }

    @Test
    fun `the fork line shows only when the setting is on and the not fork safe classes are named`() {
        val known = ImpactReport.RunDurations(
            ImpactReport.DurationState.KNOWN,
            false,
            emptyList(),
            emptyList(),
            forks = ImpactReport.Forks(true, 1, 3, "computed", 8),
            notForkSafe = listOf("c.A", "c.B"),
        )

        assertEquals(listOf("forks: 3 of 8 cores (computed)", "not fork-safe: c.A, c.B"), ReportText.durationLines(known))
        assertEquals(
            listOf("not fork-safe: c.A, c.B"),
            ReportText.durationLines(known.copy(forks = known.forks?.copy(enabled = false))),
        )
    }

    @Test
    fun `the run order is cut at fifty classes`() {
        val order = (1..53).map { "c.T$it" }
        val line = ReportText.durationLines(
            ImpactReport.RunDurations(ImpactReport.DurationState.KNOWN, true, order, emptyList()),
        ).single()

        assertTrue(line.endsWith("c.T50 and 3 more"), line)
    }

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
            "red memory: full run required, last quick red, quick run stopped at the first failure, 1 red not run, " +
                "red: a.ATest, b.BTest",
            ReportText.memoryLine(memory(red = listOf("a.ATest", "b.BTest"), quickNotRun = 1)),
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
    fun `incremental lines name the baseline when one stood in for the snapshot`() {
        val baseline = ImpactReport.Baseline("a".repeat(40), "2026-01-01T00:00:00Z")
        val used = incremental("used", id = "0123456789ab", delta = listOf("a/Core.java")).copy(baseline = baseline)
        val ignored = incremental("ignored", "filter", "0123456789ab").copy(baseline = baseline)

        assertEquals(
            "incremental: compared with baseline ${"a".repeat(40)} of 2026-01-01T00:00:00Z: 1 changed files differ",
            ReportText.incrementalLine(used, null),
        )
        assertEquals(
            "incremental: baseline 0123456789ab not used (filter), measured from the git base",
            ReportText.incrementalLine(ignored, 5),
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
    fun `missed classes are listed per reason with the run count and capped at twenty names`() {
        val many = (1..23).map { ImpactReport.Missed("a.T%02d".format(it), "no-entry", null) }
        val cache = ImpactReport.ResultCache(
            "none", null, emptyList(), emptyMap(), 1, 24,
            missed = many + ImpactReport.Missed("a.Few", "few-runs", 2) + ImpactReport.Missed("a.Red", "red", null),
        )

        val lines = ReportText.missedLines(cache)

        assertEquals(3, lines.size)
        assertEquals("runs, few-runs (1): a.Few (2 builds)", lines[0])
        assertTrue(lines[1].startsWith("runs, no-entry (23): a.T01, a.T02"), lines[1])
        assertTrue(lines[1].contains("a.T20") && !lines[1].contains("a.T21"), lines[1])
        assertTrue(lines[1].endsWith(" ... and 3 more"), lines[1])
        assertEquals("runs, red (1): a.Red", lines[2])
        assertTrue(ReportText.missedLines(ImpactReport.ResultCache("none", null, emptyList(), emptyMap(), 0, 0)).isEmpty())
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
