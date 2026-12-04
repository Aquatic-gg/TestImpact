package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.UnknownReason
import gg.aquatic.testimpact.durations.AlwaysRunCost
import gg.aquatic.testimpact.durations.AlwaysRunEntry
import gg.aquatic.testimpact.durations.DurationEntry
import gg.aquatic.testimpact.durations.DurationFile
import gg.aquatic.testimpact.durations.LongPole
import gg.aquatic.testimpact.durations.Spread
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.durations.DurationRead
import gg.aquatic.testimpact.durations.DurationResult
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RunPhase
import gg.aquatic.testimpact.escalation.state.RunResult
import gg.aquatic.testimpact.fallback.FallbackRules
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.gradle.CachedEntry
import gg.aquatic.testimpact.gradle.TaskOutcome
import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome
import gg.aquatic.testimpact.gradle.internal.ResultCacheOutcome
import gg.aquatic.testimpact.gradle.internal.SelectionDecision
import gg.aquatic.testimpact.gradle.internal.SelectionOutcome
import gg.aquatic.testimpact.gradle.internal.SelectionSettings
import gg.aquatic.testimpact.gradle.internal.TestImpactMode
import gg.aquatic.testimpact.gradle.internal.Tainting
import gg.aquatic.testimpact.graph.Edge
import gg.aquatic.testimpact.graph.EdgeKind
import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.incremental.BaselineRef
import gg.aquatic.testimpact.results.KeyRefusal
import gg.aquatic.testimpact.results.Taint
import gg.aquatic.testimpact.seed.NondeterministicCall
import gg.aquatic.testimpact.seed.SeedKind
import gg.aquatic.testimpact.seed.internal.NondeterministicApis
import gg.aquatic.testimpact.select.ReachPath
import gg.aquatic.testimpact.select.SeedSet
import gg.aquatic.testimpact.select.SelectedTest
import gg.aquatic.testimpact.select.Selection
import gg.aquatic.testimpact.select.SelectionUnknownReason
import gg.aquatic.testimpact.select.SelectReason
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReportBuilderTest {

    private val emptyTask = listOf(ReportFixtures.known(":c:test", emptyList()))

    private fun build(
        selections: List<Selection>,
        detection: ChangeDetection = ReportFixtures.changedCore(),
        seeds: SeedSet = SeedSet(emptyList()),
        scrubber: PathScrubber = ReportFixtures.scrubber,
        selectionMs: Map<String, Long> = emptyMap(),
    ) = ReportFixtures.report(selections, detection, seeds, 7, selectionMs, scrubber)

    @Test
    fun `reached test names changed file seed and reached class`() {
        val report = build(listOf(ReportFixtures.known(":c:test", listOf(ReportFixtures.reachedTest()))))

        val test = report.tasks.single().tests.single()
        assertEquals("a/src/main/java/a/Core.java", test.changedFile)
        assertEquals("a.Core", test.seedClass)
        assertEquals("c.ServiceTest\$Inner", test.reachedClass)
        assertEquals("REACHED", test.reason)
        assertEquals(listOf("c.Service", "c.ServiceTest\$Inner"), test.path.map { it.from })
        assertEquals(listOf("a.Core", "c.Service"), test.path.map { it.to })
    }

    @Test
    fun `the incremental outcome of a task reaches the report and is null when off`() {
        val used = IncrementalOutcome(
            IncrementalOutcome.State.USED, snapshotId = "0123456789ab", writtenAt = "2026-01-01T00:00:00Z",
            delta = listOf("a/Core.java"), gitDiffSelected = 4,
        )
        val ignored = IncrementalOutcome(IncrementalOutcome.State.IGNORED, reason = "filter", snapshotId = "0123456789ab")
        val selections = listOf(
            ReportFixtures.known(":a:test", emptyList()),
            ReportFixtures.known(":b:test", emptyList()),
            ReportFixtures.known(":c:test", emptyList()),
        )

        val report = ReportFixtures.report(selections, incremental = mapOf(":a:test" to used, ":b:test" to ignored))

        val (a, b, c) = report.tasks
        assertEquals(
            ImpactReport.Incremental("used", null, "0123456789ab", "2026-01-01T00:00:00Z", listOf("a/Core.java"), 4),
            a.incremental,
        )
        assertEquals("filter", b.incremental?.reason)
        assertEquals(emptyList(), b.incremental?.changedSinceSnapshot)
        assertNull(c.incremental)
        assertNull(a.incremental?.baseline)
    }

    @Test
    fun `a baseline of the outcome reaches the report`() {
        val used = IncrementalOutcome(
            IncrementalOutcome.State.USED, snapshotId = "0123456789ab", writtenAt = "2026-01-01T00:00:00Z",
            baseline = BaselineRef("a".repeat(40), "2026-01-01T00:00:00Z"),
        )

        val report = ReportFixtures.report(listOf(ReportFixtures.known(":a:test", emptyList())), incremental = mapOf(":a:test" to used))

        assertEquals(ImpactReport.Baseline("a".repeat(40), "2026-01-01T00:00:00Z"), report.tasks.single().incremental?.baseline)
    }

    @Test
    fun `the result cache outcome of a task reaches the report and is null when off`() {
        val at = Instant.parse("2026-01-01T00:00:00Z")
        val selections = listOf(
            ReportFixtures.known(":a:test", emptyList()),
            ReportFixtures.known(":b:test", emptyList()),
            ReportFixtures.known(":c:test", emptyList()),
        )

        val report = ReportFixtures.report(
            selections,
            resultCache = mapOf(
                ":a:test" to ResultCacheOutcome(2, null, mapOf(KeyRefusal.DYNAMIC to 1, KeyRefusal.NONDETERMINISTIC to 4), 1, 3),
                ":b:test" to ResultCacheOutcome(0, "mode is not auto"),
            ),
            cached = mapOf(
                ":a:test" to listOf(CachedEntry("a.OneTest", "run-1", at, 3), CachedEntry("a.TwoTest", "run-2", at, 5)),
            ),
        )

        val (a, b, c) = report.tasks
        assertEquals(
            ImpactReport.ResultCache(
                "reused", null,
                listOf(ImpactReport.Reused("a.OneTest", "run-1", "2026-01-01T00:00:00Z", 3), ImpactReport.Reused("a.TwoTest", "run-2", "2026-01-01T00:00:00Z", 5)),
                linkedMapOf("nondeterministic" to 4, "dynamic" to 1), 1, 3,
            ),
            a.resultCache,
        )
        assertEquals(ImpactReport.ResultCache("refused", "mode is not auto", emptyList(), emptyMap(), 0, 0), b.resultCache)
        assertNull(c.resultCache)
    }

    @Test
    fun `the taints of a task reach the report with their groups and first apis`() {
        val taint = Taint(
            "p.Clocked", KeyRefusal.NONDETERMINISTIC,
            listOf(NondeterministicCall(NondeterministicApis.CLOCK, "java.lang.System.currentTimeMillis")),
        )
        val outcome = ResultCacheOutcome(0, null, mapOf(KeyRefusal.NONDETERMINISTIC to 4), tainting = listOf(Tainting(taint, 4)))

        val report = ReportFixtures.report(
            listOf(ReportFixtures.known(":a:test", emptyList())),
            resultCache = mapOf(":a:test" to outcome),
        )

        assertEquals(
            listOf(
                ImpactReport.Tainting(
                    "p.Clocked", "nondeterministic", listOf("clock"), listOf("java.lang.System.currentTimeMillis"), 4,
                ),
            ),
            report.tasks.single().resultCache?.tainting,
        )
    }

    @Test
    fun `a full run whose classes were all reused is a selected task without a rule`() {
        val verdict = FallbackRules.Verdict(FullRunRule.FIRST_RUN, "first run", false)
        val full = SelectionDecision.fallback(":a:test", TestImpactMode.AUTO, verdict, ReportFixtures.changedCore(), 1)
        val decision = full.copy(
            outcome = TaskOutcome.EMPTY, fullRule = null, fullDetail = null,
            cached = listOf(CachedEntry("a.OneTest", "r", Instant.EPOCH, 3)),
        )

        val report = ReportBuilder.build(
            ":c",
            listOf(SelectionOutcome(decision, ReportFixtures.changedCore(), resultCache = ResultCacheOutcome(1))),
            ReportFixtures.scrubber,
        )

        val task = report.tasks.single()
        assertEquals(ImpactReport.Result.SELECTED, task.result)
        assertNull(task.rule)
        assertEquals(ImpactReport.Counts(0, 0, 0), task.counts)
        assertEquals("reused", task.resultCache?.state)
        assertEquals(1, task.resultCache?.reused?.size)
    }

    @Test
    fun `global test keeps the class that registers the extension as reached class`() {
        val tests = listOf(ReportFixtures.reachedTest(), ReportFixtures.globalTest())
        val test = build(listOf(ReportFixtures.known(":c:test", tests)))
            .tasks.single().tests.single { it.className == "c.OtherTest" }

        assertEquals("GLOBAL", test.reason)
        assertEquals("c.Ext", test.reachedClass)
        assertEquals("c.OtherTest", test.className)
    }

    @Test
    fun `reached class is the seed class when the path has no edges`() {
        val selected = SelectedTest("a.CoreTest", ReachPath("a/Core.java", "a.CoreTest", emptyList()), SelectReason.REACHED, true)

        val test = build(listOf(ReportFixtures.known(":a:test", listOf(selected)))).tasks.single().tests.single()

        assertEquals("a.CoreTest", test.reachedClass)
        assertTrue(test.path.isEmpty())
    }

    @Test
    fun `every unknown reason gives a full task with a rule`() {
        val selections = SelectionUnknownReason.entries.map { Selection.Unknown(":t:${it.name}", it, "detail") }

        val tasks = build(selections).tasks

        assertEquals(SelectionUnknownReason.entries.size, tasks.size)
        for (task in tasks) {
            assertEquals(ImpactReport.Result.FULL, task.result)
            assertNull(task.counts)
            val rule = assertNotNull(task.rule)
            assertTrue(rule.text.isNotBlank())
            assertEquals("detail", rule.detail)
            val reason = SelectionUnknownReason.valueOf(task.path.substringAfterLast(':'))
            val decided = FullRunRule.forSelection(reason)
            assertEquals(decided.id.uppercase().replace('-', '_'), rule.reason)
            assertEquals(decided.text, rule.text)
        }
    }

    @Test
    fun `forced rule comes from the change rule and is scrubbed`() {
        val scrubber = PathScrubber(listOf("/r/proj" to PathScrubber.ROOT))
        val verdict = FallbackRules.Verdict(FullRunRule.RESOURCE_CHANGE, "resource change at /r/proj/a.properties", true)

        val forced = assertNotNull(ReportFixtures.report(emptyTask, changeRule = verdict, scrubber = scrubber).forced)

        assertEquals("RESOURCE_CHANGE", forced.reason)
        assertEquals(FullRunRule.RESOURCE_CHANGE.text, forced.text)
        assertEquals("resource change at <root>/a.properties", forced.detail)
    }

    @Test
    fun `unknown detection gives state unknown with its reason`() {
        val detection = ChangeDetection.Unknown(UnknownReason.NOT_A_REPOSITORY, "no repository")

        val changes = build(emptyTask, detection = detection).changes

        assertEquals(ImpactReport.State.UNKNOWN, changes.state)
        assertEquals("NOT_A_REPOSITORY", changes.reason)
        assertNull(changes.baseRef)
        assertTrue(changes.files.isEmpty())
    }

    @Test
    fun `known detection lists the changed files`() {
        val changes = build(emptyTask).changes

        assertEquals(ImpactReport.State.KNOWN, changes.state)
        val file = changes.files.single()
        assertEquals("a/src/main/java/a/Core.java", file.path)
        assertEquals("MODIFIED", file.status)
        assertEquals("SOURCE", file.kind)
        assertEquals(listOf("a.Core"), file.classes)
    }

    @Test
    fun `totals count tasks tests and candidates and tasks are sorted`() {
        val selections = listOf(
            Selection.Unknown(":f:test", SelectionUnknownReason.UNKNOWN_ENGINE, "f.FakeEngine"),
            ReportFixtures.known(":c:test", listOf(ReportFixtures.reachedTest(), ReportFixtures.globalTest()), candidates = 5),
            ReportFixtures.known(":a:test", emptyList(), candidates = 3),
        )

        val report = build(selections, selectionMs = mapOf(":c:test" to 4L, ":a:test" to 1L))

        assertEquals(listOf(":a:test", ":c:test", ":f:test"), report.tasks.map { it.path })
        assertEquals(ImpactReport.Totals(tasks = 3, fullRunTasks = 1, selectedTests = 2, candidates = 8), report.totals)
        assertEquals(ImpactReport.Durations(detectionMs = 7, selectionMs = 5, totalMs = 12), report.durations)
    }

    @Test
    fun `task detail is scrubbed`() {
        val scrubber = PathScrubber(listOf("/r/proj" to PathScrubber.ROOT))
        val unknown = Selection.Unknown(":c:test", SelectionUnknownReason.GRAPH_UNKNOWN, "/r/proj/c/build/x.class: truncated")

        val rule = assertNotNull(build(listOf(unknown), scrubber = scrubber).tasks.single().rule)

        assertEquals("<root>/c/build/x.class: truncated", rule.detail)
    }

    @Test
    fun `edge kinds are kept by name`() {
        val selected = SelectedTest(
            "c.T",
            ReachPath("o", "a.A", listOf(Edge("c.T", "a.A", EdgeKind.INLINE))),
            SelectReason.REACHED,
            true,
        )

        val step = build(listOf(ReportFixtures.known(":c:test", listOf(selected)))).tasks.single().tests.single().path.single()

        assertEquals("INLINE", step.kind)
        assertNull(step.seed)
    }

    @Test
    fun `a hop through a seed link keeps its seed kind and the other edges have none`() {
        val edges = listOf(Edge("b.Svc", "a.Impl", EdgeKind.REFERENCE), Edge("c.T", "b.Svc", EdgeKind.REFERENCE))
        val selected = SelectedTest("c.T", ReachPath("o", "a.Impl", edges, mapOf(0 to SeedKind.SERVICE)), SelectReason.REACHED, true)

        val steps = build(listOf(ReportFixtures.known(":c:test", listOf(selected)))).tasks.single().tests.single().path

        assertEquals(listOf("SERVICE", null), steps.map { it.seed })
        assertTrue("\"seed\":\"SERVICE\"" in ReportJson.render(build(listOf(ReportFixtures.known(":c:test", listOf(selected))))).replace(" ", ""))
    }

    @Test
    fun `a wide change is a full task with the decision's rule`() {
        val settings = SelectionSettings.of(null, 1, 0, emptySet(), emptySet())
        val selection = ReportFixtures.known(":c:test", listOf(ReportFixtures.reachedTest()), candidates = 2)

        val report = ReportFixtures.report(listOf(selection), detection = ReportFixtures.changedTwoModules(), settings = settings)

        val task = report.tasks.single()
        assertEquals(ImpactReport.Result.FULL, task.result)
        assertNull(task.counts)
        assertTrue(task.tests.isEmpty())
        val rule = assertNotNull(task.rule)
        assertEquals("WIDE_CHANGE", rule.reason)
        assertEquals("1 of 2 test classes are affected, above 1%, changes in 2 modules", rule.detail)
        assertEquals(ImpactReport.Totals(tasks = 1, fullRunTasks = 1, selectedTests = 0, candidates = 0), report.totals)
    }

    @Test
    fun `a task decided by the mode reads no changes and shows not analysed`() {
        val decision = assertNotNull(SelectionDecision.shortCircuit(":c:test", TestImpactMode.FULL, false, 2))

        val report = ReportBuilder.build(":c", listOf(SelectionOutcome(decision)), ReportFixtures.scrubber)

        assertEquals("MODE_FULL", report.tasks.single().rule?.reason)
        assertEquals(ImpactReport.State.UNKNOWN, report.changes.state)
        assertEquals(ReportBuilder.NOT_ANALYSED, report.changes.reason)
        assertEquals("every task was decided before reading the changes", report.changes.detail)
    }

    @Test
    fun `a project without a Test task shows not analysed`() {
        val report = ReportBuilder.build(":c", emptyList(), ReportFixtures.scrubber)

        assertEquals(ReportBuilder.NOT_ANALYSED, report.changes.reason)
        assertEquals("the project has no Test task", report.changes.detail)
        assertTrue(report.tasks.isEmpty())
    }

    @Test
    fun `forced is shown only when every task that read the changes is forced alike`() {
        val verdict = FallbackRules.Verdict(FullRunRule.BUILD_LOGIC, "build.gradle.kts", true)
        val detection = ReportFixtures.changedCore()
        val settings = SelectionSettings.of(null, 60, 12, emptySet(), emptySet())
        fun forcedOutcome(path: String): SelectionOutcome =
            SelectionOutcome(SelectionDecision.fallback(path, TestImpactMode.AUTO, verdict, detection, 0), detection, changeRule = verdict.rule)
        fun selectedOutcome(path: String): SelectionOutcome {
            val selection = ReportFixtures.known(path, emptyList())
            val decision = SelectionDecision.decide(selection, detection, settings, TestImpactMode.AUTO, false, 0)
            return SelectionOutcome(decision, detection, SeedSet(emptyList()), selection)
        }

        val alike = ReportBuilder.build(":c", listOf(forcedOutcome(":c:a"), forcedOutcome(":c:b")), ReportFixtures.scrubber)
        val mixed = ReportBuilder.build(":c", listOf(forcedOutcome(":c:a"), selectedOutcome(":c:b")), ReportFixtures.scrubber)

        assertEquals("BUILD_LOGIC", alike.forced?.reason)
        assertNull(mixed.forced)
        assertEquals(ImpactReport.Result.SELECTED, mixed.tasks.single { it.path == ":c:b" }.result)
    }

    @Test
    fun `unreadable classes are listed with a scrubbed location and problem`() {
        val scrubber = PathScrubber(listOf("/r/proj" to PathScrubber.ROOT))
        val unreadable = listOf(UnreadableClass("c.Broken", "/r/proj/c/Broken.class", "bad magic in /r/proj/c/Broken.class"))
        val selections = listOf(
            ReportFixtures.known(":c:test", listOf(ReportFixtures.unreadableTest()), unreadable = unreadable),
            ReportFixtures.known(":c:other", emptyList()),
        )

        val report = build(selections, scrubber = scrubber)

        val listed = report.tasks.single { it.path == ":c:test" }
        assertEquals(1, listed.unreadable.size)
        assertEquals("c.Broken", listed.unreadable.single().className)
        assertTrue("/r/proj" !in listed.unreadable.single().location, listed.unreadable.single().location)
        assertTrue("/r/proj" !in listed.unreadable.single().problem, listed.unreadable.single().problem)
        assertEquals("UNREADABLE", listed.tests.single().reason)
        assertEquals("<root>/c/Broken.class", listed.tests.single().changedFile)
        assertEquals(emptyList(), report.tasks.single { it.path == ":c:other" }.unreadable)
    }

    @Test
    fun `unreadable classes are listed for a full run decided by a wide change`() {
        val tests = (1..15).map { ReportFixtures.unreadableTest().copy(className = "c.T$it") }
        val unreadable = listOf(UnreadableClass("c.Broken", "c/Broken.class", "truncated"))

        val selection = ReportFixtures.known(":c:test", tests, candidates = 20, unreadable = unreadable)
        val task = ReportFixtures.report(listOf(selection), detection = ReportFixtures.changedTwoModules()).tasks.single()

        assertEquals(ImpactReport.Result.FULL, task.result)
        assertEquals(listOf("c.Broken"), task.unreadable.map { it.className })
    }

    @Test
    fun `a task without a selection lists no unreadable class`() {
        val unknown = Selection.Unknown(":c:test", SelectionUnknownReason.ANALYSIS_ERROR, "x")

        assertEquals(emptyList(), build(listOf(unknown)).tasks.single().unreadable)
    }

    @Test
    fun `the red memory is picked by task path and a missing key is none`() {
        val red = RedState(true, setOf("c.ServiceTest"), false, RunPhase.QUICK, RunResult.RED)
        val report = ReportFixtures.report(
            listOf(ReportFixtures.known(":c:test", emptyList()), ReportFixtures.known(":c:other", emptyList())),
            memory = mapOf(":c:test" to red, ":c:unrelated" to RedState.CORRUPT),
        )

        val known = report.tasks.single { it.path == ":c:test" }.redMemory
        assertEquals(RedMemory.MemoryState.KNOWN, known.state)
        assertEquals(listOf("c.ServiceTest"), known.red)
        assertEquals(ImpactReport.Result.SELECTED, report.tasks.single { it.path == ":c:test" }.result)
        assertEquals(RedMemory.NONE, report.tasks.single { it.path == ":c:other" }.redMemory)
    }

    private fun history(vararg entries: DurationEntry) =
        DurationRead.Known(3, entries.associateBy { it.className })

    private fun evenHistory() = history(
        DurationEntry("c.ServiceTest", 10_000, DurationResult.GREEN, 3),
        DurationEntry("c.B", 10_000, DurationResult.GREEN, 3),
        DurationEntry("c.C", 10_000, DurationResult.GREEN, 3),
        DurationEntry("c.D", 10_000, DurationResult.GREEN, 3),
    )

    @Test
    fun `the fork rule counts every recorded class while the task owes a full run`() {
        val selections = listOf(ReportFixtures.known(":c:test", listOf(ReportFixtures.reachedTest())))
        val setting = ForkSetting(true, mapOf(":c:test" to 1), 8)

        val narrowed = ReportFixtures.report(selections, durations = mapOf(":c:test" to evenHistory()), forkSetting = setting)
        val owed = ReportFixtures.report(
            selections,
            memory = mapOf(":c:test" to RedState(true, setOf("c.B"), false, RunPhase.FULL, RunResult.RED)),
            durations = mapOf(":c:test" to evenHistory()),
            forkSetting = setting,
        )

        assertEquals(1, narrowed.tasks.single().durations.forks?.computed)
        val shown = owed.tasks.single()
        assertTrue(shown.redMemory.fullRunRequired)
        assertEquals(ImpactReport.Forks(true, 1, 4, "computed", 8), shown.durations.forks)
    }

    @Test
    fun `classes the result cache leaves out are neither ordered nor counted by the fork rule`() {
        val read = history(
            DurationEntry("c.ServiceTest", 20_000, DurationResult.GREEN, 3),
            DurationEntry("c.OtherTest", 20_000, DurationResult.GREEN, 3),
        )
        val setting = ForkSetting(true, mapOf(":c:test" to 1), 8)
        val both = listOf(ReportFixtures.known(":c:test", listOf(ReportFixtures.reachedTest(), ReportFixtures.globalTest())))
        val alone = listOf(ReportFixtures.known(":c:test", listOf(ReportFixtures.globalTest())))

        val reused = ReportFixtures.report(
            both,
            resultCache = mapOf(":c:test" to ResultCacheOutcome(1, null)),
            cached = mapOf(":c:test" to listOf(CachedEntry("c.ServiceTest", "run-1", Instant.EPOCH, 3))),
            durations = mapOf(":c:test" to read),
            ordering = true,
            forkSetting = setting,
        ).tasks.single().durations
        val expected = ReportFixtures.report(
            alone, durations = mapOf(":c:test" to read), ordering = true, forkSetting = setting,
        ).tasks.single().durations

        assertEquals(listOf("c.OtherTest"), reused.order)
        assertEquals(expected.forks, reused.forks)
    }

    @Test
    fun `a task without a duration history shows no fork rule`() {
        val report = ReportFixtures.report(
            listOf(ReportFixtures.known(":c:test", listOf(ReportFixtures.reachedTest()))),
            forkSetting = ForkSetting(true, mapOf(":c:test" to 1), 8),
        )

        val durations = report.tasks.single().durations
        assertEquals(ImpactReport.DurationState.NONE, durations.state)
        assertNull(durations.forks)
    }

    @Test
    fun `durations show the slowest classes first and order the selected classes when ordering is on`() {
        val read = history(
            DurationEntry("c.ServiceTest", 900, DurationResult.GREEN, 3),
            DurationEntry("c.OtherTest", 50, DurationResult.GREEN, 3),
            DurationEntry("c.Slow", 5000, DurationResult.RED, 3),
        )
        val selections = listOf(ReportFixtures.known(":c:test", listOf(ReportFixtures.reachedTest(), ReportFixtures.globalTest())))

        val on = ReportFixtures.report(selections, durations = mapOf(":c:test" to read), ordering = true).tasks.single().durations
        val off = ReportFixtures.report(selections, durations = mapOf(":c:test" to read)).tasks.single().durations

        assertEquals(ImpactReport.DurationState.KNOWN, on.state)
        assertEquals(listOf("c.Slow", "c.ServiceTest", "c.OtherTest"), on.slowest.map { it.className })
        assertEquals(listOf(5000L, 900L, 50L), on.slowest.map { it.durationMs })
        assertEquals("red", on.slowest.first().result)
        assertEquals(listOf("c.OtherTest", "c.ServiceTest"), on.order)
        assertTrue(on.ordering)
        assertEquals(emptyList(), off.order)
        assertEquals(on.slowest, off.slowest)
    }

    @Test
    fun `a dominant class is the long pole and the always run cost and the spread are derived`() {
        val read = history(
            DurationEntry("c.Slow", 7100, DurationResult.GREEN, 3, runs = 3, minMs = 2000, maxMs = 7100),
            DurationEntry("c.GuardTest", 100, DurationResult.GREEN, 3, runs = 3, minMs = 90, maxMs = 120),
            DurationEntry("c.OtherTest", 800, DurationResult.GREEN, 3),
        )
        val durations = ReportFixtures.report(
            listOf(ReportFixtures.known(":c:test", emptyList())),
            durations = mapOf(":c:test" to read),
            durationRules = SeedRules.of(emptyList(), listOf("c.Guard*")),
        ).tasks.single().durations

        assertEquals(LongPole("c.Slow", 7100, 8000, 88), durations.longPole)
        assertEquals(AlwaysRunCost(100, listOf(AlwaysRunEntry("c.GuardTest", 100, 3))), durations.alwaysRun)
        assertEquals(listOf(Spread("c.Slow", 2000, 7100, 3)), durations.spread)
    }

    @Test
    fun `no always run match is null and none or damaged files add nothing`() {
        val read = history(DurationEntry("c.Slow", 700, DurationResult.GREEN, 3))
        val report = ReportFixtures.report(
            listOf(ReportFixtures.known(":c:test", emptyList()), ReportFixtures.known(":c:bad", emptyList()), ReportFixtures.known(":c:none", emptyList())),
            durations = mapOf(":c:test" to read, ":c:bad" to DurationRead.Damaged),
        )

        assertEquals(null, report.tasks.single { it.path == ":c:test" }.durations.alwaysRun)
        for (path in listOf(":c:bad", ":c:none")) {
            val shown = report.tasks.single { it.path == path }.durations
            assertEquals(null, shown.longPole)
            assertEquals(null, shown.alwaysRun)
            assertEquals(emptyList(), shown.spread)
        }
    }

    @Test
    fun `a one class history is a long pole of one hundred percent`() {
        val read = history(DurationEntry("c.Only", 4200, DurationResult.GREEN, 3))

        val durations = ReportFixtures.report(
            listOf(ReportFixtures.known(":c:test", emptyList())),
            durations = mapOf(":c:test" to read),
        ).tasks.single().durations

        assertEquals(LongPole("c.Only", 4200, 4200, 100), durations.longPole)
        assertEquals(emptyList(), durations.spread)
    }

    @Test
    fun `a version one entry has no spread and raises no warning state`() {
        val read = DurationFile.parse("testimpact-durations 1\nrun=2\nc.Old\t3000\tgreen\t2\nc.Fast\t500\tgreen\t2\n")

        val durations = ReportFixtures.report(
            listOf(ReportFixtures.known(":c:test", emptyList())),
            durations = mapOf(":c:test" to read),
        ).tasks.single().durations

        assertEquals(ImpactReport.DurationState.KNOWN, durations.state)
        assertEquals(LongPole("c.Old", 3000, 3500, 85), durations.longPole)
        assertEquals(emptyList(), durations.spread)
        assertEquals(emptyList(), durations.notForkSafe)
    }

    @Test
    fun `the fork rules are shown with the own count and the not fork safe classes are named`() {
        val read = history(
            DurationEntry("c.A", 10_000, DurationResult.GREEN, 4),
            DurationEntry("c.B", 10_000, DurationResult.GREEN, 4),
            DurationEntry("c.C", 10_000, DurationResult.GREEN, 4),
            DurationEntry("c.D", 10_000, DurationResult.GREEN, 4, forkedRedRun = 2, singleGreenRun = 3),
        )
        val clean = history(
            DurationEntry("c.A", 10_000, DurationResult.GREEN, 4),
            DurationEntry("c.B", 10_000, DurationResult.GREEN, 4),
            DurationEntry("c.C", 10_000, DurationResult.GREEN, 4),
            DurationEntry("c.D", 10_000, DurationResult.GREEN, 4),
        )
        val selections = listOf(ReportFixtures.known(":c:test", emptyList()), ReportFixtures.known(":c:other", emptyList()))

        val report = ReportFixtures.report(
            selections,
            durations = mapOf(":c:test" to read, ":c:other" to clean),
            forkSetting = ForkSetting(true, mapOf(":c:test" to 1), 8),
        )

        val named = report.tasks.single { it.path == ":c:test" }.durations
        assertEquals(listOf("c.D"), named.notForkSafe)
        assertEquals(ImpactReport.Forks(true, 1, 1, "not-fork-safe", 8), named.forks)
        assertEquals(ImpactReport.Forks(true, 1, 4, "computed", 8), report.tasks.single { it.path == ":c:other" }.durations.forks)
    }

    @Test
    fun `slowest lists at most ten classes and breaks ties by name`() {
        val read = history(*(1..14).map { DurationEntry("c.T${"%02d".format(it)}", 100, DurationResult.GREEN, 1) }.toTypedArray())

        val slowest = ReportFixtures.report(
            listOf(ReportFixtures.known(":c:test", emptyList())),
            durations = mapOf(":c:test" to read),
        ).tasks.single().durations.slowest

        assertEquals((1..10).map { "c.T${"%02d".format(it)}" }, slowest.map { it.className })
    }

    @Test
    fun `missing and damaged duration files are none and damaged without order or slowest`() {
        val report = ReportFixtures.report(
            listOf(ReportFixtures.known(":c:test", emptyList()), ReportFixtures.known(":c:other", emptyList())),
            durations = mapOf(":c:test" to DurationRead.Damaged),
            ordering = true,
        )

        val damaged = report.tasks.single { it.path == ":c:test" }.durations
        assertEquals(ImpactReport.DurationState.DAMAGED, damaged.state)
        assertEquals(emptyList(), damaged.order)
        assertEquals(emptyList(), damaged.slowest)
        assertEquals(ImpactReport.DurationState.NONE, report.tasks.single { it.path == ":c:other" }.durations.state)
    }
}
