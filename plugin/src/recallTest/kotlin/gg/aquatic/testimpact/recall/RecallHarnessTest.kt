package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome.State
import gg.aquatic.testimpact.gradle.internal.SelectionMode
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class RecallHarnessTest {

    @TempDir
    lateinit var temp: Path

    private val source = """
        |package a;
        |
        |class A {
        |    int f(int x) {
        |        if (x > 0) {
        |            return 1;
        |        }
        |        return 0;
        |    }
        |}
        |
    """.trimMargin()

    private val relative = "m/src/main/java/a/A.java"

    private fun project(): Path {
        val file = temp.resolve(relative)
        Files.createDirectories(file.parent)
        if (!Files.exists(file)) Files.writeString(file, source)
        Files.createDirectories(temp.resolve("m/build/src/main"))
        Files.writeString(temp.resolve("m/build/src/main/Ignored.java"), source)
        return temp
    }

    /** Fails class ATest whenever the file differs from the original; what the selection runs is the test's choice. */
    private inner class FakeRuns(
        private val executedInSelection: Set<String>,
        private val compiles: Boolean = true,
        private val failsOnce: Boolean = false,
        private val problems: List<String> = emptyList(),
        private val original: String = source,
        private val unownedFailures: List<String> = emptyList(),
    ) : BuildRuns {
        private var lastMutated: String? = null
        private var calls = 0

        private fun content() = Files.readString(temp.resolve(relative))
        private fun mutated() = content() != original

        override fun full(): FullRun {
            if (!mutated()) return FullRun(true, mapOf("m:test" to TestResults(setOf("ATest", "BTest"), emptySet())))
            if (!compiles) return FullRun(false, emptyMap())
            calls = if (lastMutated == content()) calls + 1 else 1
            lastMutated = content()
            val fails = !failsOnce || calls == 1
            return FullRun(
                true, mapOf("m:test" to TestResults(setOf("ATest", "BTest"), if (fails) setOf("ATest") else emptySet())),
                inconclusive = unownedFailures.isNotEmpty(), notes = unownedFailures,
            )
        }

        override fun selecting(): SelectedRun = SelectedRun(
            mapOf("m:test" to TestResults(executedInSelection, emptySet())),
            mapOf("m:test" to SelectionRecord(executedInSelection, "SELECTED", null, 1, executedInSelection.size, 2)),
            problems,
        )
    }

    private fun harness(runs: BuildRuns, maxMutants: Int? = null, budget: Duration? = null, clock: () -> Long = System::nanoTime) =
        RecallHarness(project(), runs, seed = 4, maxMutants = maxMutants, budget = budget, nanoTime = clock)

    @Test
    fun `every mutant is caught when the selection runs the failing class`() {
        val run = harness(FakeRuns(setOf("ATest"))).run()
        assertTrue(run.score.total.mutants >= 2)
        assertEquals(run.score.total.mutants, run.score.total.caught)
        assertEquals(1.0, run.score.total.recall)
        assertTrue(run.score.escaped.isEmpty())
        assertEquals(run.planned, run.measured)
    }

    @Test
    fun `a selection that skips the failing class escapes with its record`() {
        val run = harness(FakeRuns(setOf("BTest"))).run()
        assertEquals(run.score.total.killed, run.score.total.escaped)
        assertTrue(run.score.escaped.isNotEmpty())
        val escape = run.score.escaped.first()
        assertEquals(setOf("ATest"), escape.missed)
        assertTrue("task m:test: outcome SELECTED" in escape.observation.detail, escape.observation.detail)
        assertEquals(0.0, run.score.total.recall)
    }

    @Test
    fun `a failure no task owns in a mutant's full build is a harness mismatch, not only an unattributed mutant`() {
        val run = harness(FakeRuns(setOf("ATest"), unownedFailures = listOf("build failed: Configuration cache problems"))).run()
        assertTrue(run.mismatches.any { it.contains("harness fault, build failed: Configuration cache problems") }, run.mismatches.toString())
    }

    @Test
    fun `an escape whose failure does not reproduce is flaky, not escaped`() {
        val run = harness(FakeRuns(setOf("BTest"), failsOnce = true)).run()
        assertEquals(0, run.score.total.escaped)
        assertEquals(run.score.total.mutants, run.score.total.flaky)
    }

    @Test
    fun `a first-run fallback of a mutant is a harness fault and the baseline is the primed run`() {
        val inner = FakeRuns(setOf("ATest"))
        var primed = 0
        val runs = object : BuildRuns {
            override fun full(): FullRun = inner.full()
            override fun prime(): FullRun = inner.full().also { primed++ }
            override fun selecting(): SelectedRun = inner.selecting().let { selected ->
                selected.copy(records = selected.records.mapValues { it.value.copy(outcome = "FULL", fullRule = "first-run") })
            }
        }
        val run = harness(runs).run()
        assertEquals(1, primed)
        assertEquals(run.measured, run.mismatches.count { "harness fault" in it && "m:test" in it })
    }

    /** [inner] plus a task such as a smoke module's `test` that runs no class and so records no run history and no snapshot. */
    private fun withIdleTask(inner: BuildRuns, idleRecord: SelectionRecord): BuildRuns = object : BuildRuns by inner {
        override fun full(): FullRun = inner.full().let { it.copy(results = it.results + ("smoke:test" to TestResults.EMPTY)) }

        override fun selecting(): SelectedRun = inner.selecting().let { it.copy(records = it.records + ("smoke:test" to idleRecord)) }

        override fun selecting(incremental: Boolean): SelectedRun =
            inner.selecting(incremental).let { it.copy(records = it.records + ("smoke:test" to idleRecord)) }
    }

    private val idleFirstRun = SelectionRecord(
        null, "FULL", "first-run", 0, null, null, incremental = IncrementalLine(State.NONE),
    )

    @Test
    fun `a task that ran no test class is not a first-run fault of the selecting build`() {
        val run = harness(withIdleTask(FakeRuns(setOf("ATest")), idleFirstRun)).run()
        assertEquals(emptyList(), run.mismatches)
        assertEquals(emptyList(), RecallGate.failures(run))
    }

    /** No full rule, so only the snapshot check can see it: without the filter the `NONE` state is a fault of a fresh mode. */
    private val idleNoSnapshot = SelectionRecord(null, "FULL", null, 0, null, null, incremental = IncrementalLine(State.NONE))

    @Test
    fun `a task that ran no test class promises no snapshot state to an incremental mode`() {
        val inner = IncrementalRuns(FakeRuns(setOf("ATest")), used, mutableListOf())
        val run = incrementalHarness(withIdleTask(inner, idleNoSnapshot), IncrementalScenario.FRESH).run()
        assertEquals(emptyList(), run.perMode.getValue("incremental-fresh").faults)
        assertEquals(emptyList(), RecallGate.failures(run))
    }

    @Test
    fun `a task the oracle left no results for is not known to be idle and keeps its first-run fault`() {
        val inner = FakeRuns(setOf("ATest"))
        val runs = object : BuildRuns by inner {
            override fun selecting(): SelectedRun =
                inner.selecting().let { it.copy(records = it.records + ("lost:test" to idleFirstRun)) }
        }
        val run = harness(runs).run()
        assertEquals(run.measured, run.mismatches.count { "harness fault" in it && "lost:test ran on the first-run fallback" in it })
    }

    @Test
    fun `a task that ran test classes is still a first-run fault`() {
        val inner = FakeRuns(setOf("ATest"))
        val runs = object : BuildRuns by inner {
            override fun full(): FullRun = inner.full().let { it.copy(results = it.results + ("n:test" to TestResults(setOf("NTest"), emptySet()))) }
            override fun selecting(): SelectedRun =
                inner.selecting().let { it.copy(records = it.records + ("n:test" to idleFirstRun)) }
        }
        val run = harness(runs).run()
        assertEquals(run.measured, run.mismatches.count { "harness fault" in it && "n:test ran on the first-run fallback" in it })
    }

    @Test
    fun `a mutant that does not compile is stillborn and never runs the selecting build`() {
        val run = harness(FakeRuns(setOf("ATest"), compiles = false)).run()
        assertEquals(run.score.total.mutants, run.score.total.stillborn)
        assertEquals(0, run.score.total.killed)
    }

    @Test
    fun `filter problems are reported with the mutant id`() {
        val run = harness(FakeRuns(setOf("ATest"), problems = listOf("m:test ran 1 class(es) its selection file does not list"))).run()
        assertEquals(run.measured, run.mismatches.size)
        assertTrue(run.mismatches.all { it.startsWith("m/src/main/java/a/A.java:") })
    }

    @Test
    fun `the source file is byte for byte restored after every mutant`() {
        val before = Files.readAllBytes(project().resolve(relative))
        harness(FakeRuns(setOf("ATest"))).run()
        assertContentEquals(before, Files.readAllBytes(temp.resolve(relative)))
    }

    private val awkward = "package a;\r\n// café ü €\r\nclass A {\r\n    int f(int x) {\r\n        if (x > 0) {\r\n            return 1;\r\n        }\r\n        return 0;\r\n    }\r\n}\r\n"
        .toByteArray(Charsets.UTF_8)

    @Test
    fun `non-ascii and crlf content is restored byte for byte after every mutant`() {
        val file = temp.resolve(relative)
        Files.createDirectories(file.parent)
        Files.write(file, awkward)
        val run = harness(FakeRuns(setOf("ATest"), original = String(awkward, Charsets.UTF_8))).run()
        assertTrue(run.measured > 0)
        assertContentEquals(awkward, Files.readAllBytes(file))
    }

    @Test
    fun `the source file is restored when the build throws`() {
        val file = temp.resolve(relative)
        Files.createDirectories(file.parent)
        Files.write(file, awkward)
        val runs = object : BuildRuns {
            private var calls = 0
            override fun full(): FullRun {
                if (calls++ > 0) throw IllegalStateException("build crashed")
                return FullRun(true, mapOf("m:test" to TestResults(setOf("ATest"), emptySet())))
            }

            override fun selecting() = SelectedRun(emptyMap(), emptyMap())
        }
        val failure = kotlin.runCatching { harness(runs).run() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException && failure.message == "build crashed", failure.toString())
        assertContentEquals(awkward, Files.readAllBytes(file))
    }

    @Test
    fun `files under build directories are not mutated or listed`() {
        val plan = harness(FakeRuns(emptySet())).plan()
        assertTrue(plan.isNotEmpty())
        assertTrue(plan.all { it.path == relative })
    }

    @Test
    fun `the plan is the same for the same seed and covers every kind first when capped`() {
        val all = harness(FakeRuns(emptySet())).plan()
        assertEquals(all, harness(FakeRuns(emptySet())).plan())
        val capped = harness(FakeRuns(emptySet()), maxMutants = 2).plan()
        assertEquals(all.take(2), capped)
        assertEquals(2, capped.map { it.kind }.distinct().size)
    }

    @Test
    fun `an exhausted budget stops the run and marks it partial`() {
        var now = 0L
        val clock = { now.also { now += Duration.ofMinutes(5).toNanos() } }
        val run = harness(FakeRuns(setOf("ATest")), budget = Duration.ofMinutes(8), clock = clock).run()
        assertTrue(run.partial)
        assertTrue(run.measured < run.planned)
    }

    @Test
    fun `an unmodified project that does not compile stops the run`() {
        val runs = object : BuildRuns {
            override fun full() = FullRun(false, emptyMap())
            override fun selecting() = SelectedRun(emptyMap(), emptyMap())
        }
        val failure = kotlin.runCatching { harness(runs).run() }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun `an unmodified project whose tests did not run or have no verdict stops the run`() {
        for (baseline in listOf(FullRun(true, emptyMap()), FullRun(true, mapOf("m:test" to TestResults(setOf("ATest"), emptySet())), inconclusive = true))) {
            val runs = object : BuildRuns {
                override fun full() = baseline
                override fun selecting() = SelectedRun(emptyMap(), emptyMap())
            }
            val failure = kotlin.runCatching { harness(runs).run() }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException, "baseline $baseline")
            assertTrue(failure.message.orEmpty().startsWith("The build of the unmodified project"), failure.message)
        }
    }

    private val snapshotKey = "m/build/testimpact/incremental/test.snapshot"

    /** The fake builds plus snapshots: [line] is what every incremental selecting build prints, [events] the order of the calls. */
    private inner class IncrementalRuns(
        private val inner: FakeRuns,
        private val line: IncrementalLine?,
        val events: MutableList<String>,
        private val recorded: Map<String, ByteArray> = mapOf(snapshotKey to "S".toByteArray()),
        private val failOnIncremental: Int = Int.MAX_VALUE,
    ) : BuildRuns {
        val treeAtSelecting = mutableListOf<String>()
        private var incrementalBuilds = 0

        override fun full(): FullRun = inner.full()

        override fun selecting(): SelectedRun = inner.selecting().also { events += "selecting:git" }

        override fun selecting(incremental: Boolean): SelectedRun {
            if (!incremental) return selecting()
            events += "selecting:incremental"
            treeAtSelecting += Files.readString(temp.resolve(relative))
            check(++incrementalBuilds < failOnIncremental) { "build crashed" }
            val selected = inner.selecting()
            return selected.copy(records = selected.records.mapValues { it.value.copy(incremental = line) })
        }

        override fun snapshots(): Map<String, ByteArray> = recorded

        override fun restoreSnapshots(snapshots: Map<String, ByteArray>) {
            events += "restore:${snapshots.size}"
        }
    }

    private fun incrementalHarness(runs: BuildRuns, vararg scenarios: IncrementalScenario) = RecallHarness(
        project(), runs, seed = 4, modes = listOf(GitDiffMode) + scenarios.map(::IncrementalMode),
    )

    private val used = IncrementalLine(State.USED, delta = 1)

    @Test
    fun `an incremental mode builds with the flag from the snapshots it prepared on the tree it prepared`() {
        val events = mutableListOf<String>()
        val runs = IncrementalRuns(FakeRuns(setOf("ATest")), used, events)
        val run = incrementalHarness(runs, IncrementalScenario.FRESH).run()
        val mode = run.perMode.getValue("incremental-fresh")
        assertEquals(emptyList(), mode.faults)
        assertEquals(emptyList(), RecallGate.failures(run))
        assertTrue(mode.measured > 0 && mode.measured == mode.planned)
        val builds = events.withIndex().filter { it.value == "selecting:incremental" }.map { it.index }
        assertTrue(builds.all { it > 0 && events[it - 1].startsWith("restore:") })
        assertEquals(mode.measured, builds.count { events[it - 1] == "restore:1" })
        assertEquals(1, builds.count { events[it - 1] == "restore:0" })
        assertTrue(runs.treeAtSelecting.drop(1).all { "// recall-prior A" in it })
        assertContentEquals(source.toByteArray(), Files.readAllBytes(temp.resolve(relative)))
        assertEquals("restore:0", events.last())
    }

    @Test
    fun `a snapshot state other than the scenario promises is a harness fault that fails the gate`() {
        val runs = IncrementalRuns(FakeRuns(setOf("ATest")), IncrementalLine(State.IGNORED, reason = "base"), mutableListOf())
        val run = incrementalHarness(runs, IncrementalScenario.FRESH).run()
        val mode = run.perMode.getValue("incremental-fresh")
        assertEquals(mode.measured, mode.faults.count { "harness fault" in it && "m:test" in it })
        assertTrue(run.mismatches.all { it.startsWith("[incremental-fresh] ") })
        assertTrue(RecallGate.failures(run).isNotEmpty())
    }

    @Test
    fun `a build that prints no incremental line at all is a harness fault`() {
        val run = incrementalHarness(IncrementalRuns(FakeRuns(setOf("ATest")), null, mutableListOf()), IncrementalScenario.FRESH).run()
        assertTrue(run.perMode.getValue("incremental-fresh").faults.all { "no task printed an incremental line" in it })
        assertTrue(RecallGate.failures(run).isNotEmpty())
    }

    /** Every task of the incremental build ran in full by [rule] and printed [line]. */
    private fun ranInFull(rule: String?, line: IncrementalLine?): BuildRuns {
        val base = IncrementalRuns(FakeRuns(setOf("ATest")), line, mutableListOf())
        return object : BuildRuns by base {
            override fun selecting(incremental: Boolean): SelectedRun {
                val selected = base.selecting(incremental)
                if (!incremental) return selected
                return selected.copy(records = selected.records.mapValues { it.value.copy(fullRule = rule, incremental = line) })
            }
        }
    }

    @Test
    fun `a task a change rule ran in full promises no snapshot state, but a mode that never checked one is a fault`() {
        for (rule in listOf("build-logic", "resource-change")) {
            for (line in listOf(null, IncrementalLine(State.IGNORED, reason = "left-diff"))) {
                val run = incrementalHarness(ranInFull(rule, line), IncrementalScenario.FRESH).run()
                val faults = run.perMode.getValue("incremental-fresh").faults
                assertEquals(1, faults.size, "$rule $faults")
                assertTrue("never checked" in faults.single() && "no task printed" !in faults.single(), faults.single())
                assertTrue(RecallGate.failures(run).isNotEmpty())
            }
        }
    }

    @Test
    fun `one sampled mutant that reached a narrowable task is enough to have checked the state`() {
        val base = IncrementalRuns(FakeRuns(setOf("ATest")), used, mutableListOf())
        var builds = 0
        val runs = object : BuildRuns by base {
            override fun selecting(incremental: Boolean): SelectedRun {
                val selected = base.selecting(incremental)
                if (!incremental || builds++ != 1) return selected.copy(records = selected.records.mapValues { it.value.copy(fullRule = "build-logic") })
                return selected
            }
        }
        val run = incrementalHarness(runs, IncrementalScenario.FRESH).run()
        assertEquals(emptyList(), run.perMode.getValue("incremental-fresh").faults)
    }

    @Test
    fun `a build with no task records at all is a fault that names the missing line`() {
        val base = IncrementalRuns(FakeRuns(setOf("ATest")), used, mutableListOf())
        val runs = object : BuildRuns by base {
            override fun selecting(incremental: Boolean): SelectedRun =
                base.selecting(incremental).copy(records = if (incremental) emptyMap() else base.selecting(false).records)
        }
        val faults = incrementalHarness(runs, IncrementalScenario.FRESH).run().perMode.getValue("incremental-fresh").faults
        assertTrue(faults.isNotEmpty() && faults.any { "no task printed an incremental line" in it }, "$faults")
    }

    @Test
    fun `a wide change is still checked against the snapshot state`() {
        val run = incrementalHarness(ranInFull("wide-change", IncrementalLine(State.IGNORED, reason = "base")), IncrementalScenario.FRESH).run()
        assertTrue(run.perMode.getValue("incremental-fresh").faults.any { "harness fault" in it })
    }

    @Test
    fun `a fresh build with two changed files is a fault where the mutant is in the prior edit file`() {
        val twice = IncrementalLine(State.USED, delta = 2)
        val run = incrementalHarness(IncrementalRuns(FakeRuns(setOf("ATest")), twice, mutableListOf()), IncrementalScenario.FRESH).run()
        val faults = run.perMode.getValue("incremental-fresh").faults
        assertTrue(faults.isNotEmpty() && faults.all { "expected a snapshot used with 1 changed file" in it }, "$faults")
    }

    @Test
    fun `a scenario whose priming left no snapshot measures nothing and fails the gate`() {
        val runs = IncrementalRuns(FakeRuns(setOf("ATest")), used, mutableListOf(), recorded = emptyMap())
        val run = incrementalHarness(runs, IncrementalScenario.FRESH, IncrementalScenario.ABSENT).run()
        assertEquals(0, run.perMode.getValue("incremental-fresh").measured)
        assertTrue(run.perMode.getValue("incremental-fresh").faults.single().contains("left no snapshot"))
        assertTrue(RecallGate.failures(run).any { it.startsWith("incremental-fresh: harness fault") })
    }

    @Test
    fun `the other worktree scenario is a fault where the builds cannot make a second work tree`() {
        val run = incrementalHarness(IncrementalRuns(FakeRuns(setOf("ATest")), used, mutableListOf()), IncrementalScenario.OTHER_WORKTREE).run()
        assertTrue(run.perMode.getValue("incremental-other-worktree").faults.single().contains("left no snapshot"))
    }

    @Test
    fun `the prior edit and the snapshots are put back when an incremental build throws`() {
        val events = mutableListOf<String>()
        val runs = IncrementalRuns(FakeRuns(setOf("ATest")), used, events, failOnIncremental = 2)
        val failure = kotlin.runCatching { incrementalHarness(runs, IncrementalScenario.STALE).run() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException && failure.message == "build crashed", failure.toString())
        assertContentEquals(source.toByteArray(), Files.readAllBytes(temp.resolve(relative)))
        assertEquals("restore:0", events.last())
    }

    @Test
    fun `the sample of a mode is deterministic and drawn from the plan`() {
        val plan = incrementalHarness(IncrementalRuns(FakeRuns(emptySet()), used, mutableListOf())).plan()
        for (scenario in IncrementalScenario.entries) {
            val mode = IncrementalMode(scenario)
            assertEquals(mode.sample(plan), mode.sample(plan))
            assertTrue(plan.containsAll(mode.sample(plan)))
        }
    }

    /** The builds of a second work tree: they see the mutant there and nowhere else, and fail ATest while it is applied. */
    private inner class RoutedRuns(private val root: Path, private val missing: Set<String>) : BuildRuns {
        val projectAtSelecting = mutableListOf<String>()
        val rootAtSelecting = mutableListOf<String>()
        var fullBuilds = 0

        private fun mutatedHere() = Files.readString(root.resolve(relative)) != source

        override fun full(): FullRun {
            fullBuilds++
            val failing = if (mutatedHere()) setOf("ATest") else emptySet()
            return FullRun(true, mapOf("m:test" to TestResults(setOf("ATest", "BTest"), failing)))
        }

        override fun selecting(): SelectedRun = error("the mode selects with its own flag")

        override fun selecting(incremental: Boolean): SelectedRun {
            projectAtSelecting += Files.readString(temp.resolve(relative))
            rootAtSelecting += Files.readString(root.resolve(relative))
            val selected = FakeRuns(missing).selecting()
            return selected.copy(records = selected.records.mapValues { it.value.copy(incremental = used) })
        }
    }

    private inner class RoutedMode(private val ready: PreparedMode) : HarnessMode {
        override val id = "routed"
        override val selection = SelectionMode.INCREMENTAL
        override val incremental = true
        override fun sample(planned: List<Mutant>) = planned
        override fun prepare(environment: ModeEnvironment) = ready
        override fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String? = null
    }

    private fun routedMode(second: Path, own: BuildRuns, promise: String? = null): PreparedMode {
        Files.createDirectories(second.resolve(relative).parent)
        Files.writeString(second.resolve(relative), source)
        return object : PreparedMode {
            override val fault: String? = null
            override val root: Path = second
            override val builds: BuildRuns = own
            override fun touches(mutant: Mutant) = false
            override fun expect(line: IncrementalLine): String? = promise
            override fun enter() {}
            override fun exit() {}
            override fun close() {}
        }
    }

    @Test
    fun `a mode with a checkout of its own gets the mutant there, builds there and rechecks a miss there`() {
        val second = Files.createTempDirectory("recall-second")
        try {
            routing(second)
        } finally {
            second.toFile().deleteRecursively()
        }
    }

    private fun routing(second: Path) {
        val routed = RoutedRuns(second, setOf("BTest"))
        val harness = RecallHarness(project(), FakeRuns(setOf("ATest")), seed = 4, modes = listOf(RoutedMode(routedMode(second, routed))))
        val run = harness.run()
        val mode = run.perMode.getValue("routed")
        assertTrue(mode.measured > 0)
        assertEquals(emptyList(), mode.faults)
        assertTrue(routed.rootAtSelecting.all { it != source })
        assertTrue(routed.projectAtSelecting.all { it == source })
        assertEquals(mode.measured, routed.fullBuilds)
        assertEquals(0, mode.score.total.flaky)
        assertEquals(mode.score.total.killed, mode.score.total.escaped)
        assertContentEquals(source.toByteArray(), Files.readAllBytes(second.resolve(relative)))
    }

    @Test
    fun `what a prepared mode promises about a task line surfaces as a fault of the mode`() {
        val second = Files.createTempDirectory("recall-second")
        try {
            promising(second)
        } finally {
            second.toFile().deleteRecursively()
        }
    }

    private fun promising(second: Path) {
        val routed = RoutedRuns(second, setOf("ATest"))
        val mode = RoutedMode(routedMode(second, routed, promise = "expected the moon"))
        val run = RecallHarness(project(), FakeRuns(setOf("ATest")), seed = 4, modes = listOf(mode)).run()
        val faults = run.perMode.getValue("routed").faults
        assertTrue(faults.isNotEmpty() && faults.all { "harness fault" in it && "expected the moon" in it }, "$faults")
        assertTrue(RecallGate.failures(run).isNotEmpty())
    }

    private val constantRelative = "m/src/main/kotlin/Defaults.kt"
    private val gateRelative = "m/src/main/kotlin/m/Gate.kt"
    private val pickRelative = "m/src/main/kotlin/m/Pick.kt"

    /** The files of the result-cache tests besides [relative], and the class whose test each one breaks when it changes. */
    private val cacheSources = linkedMapOf(
        constantRelative to "object Defaults {\n    const val LIMIT = 5\n    const val NAME = \"x\"\n}\n",
        gateRelative to "package m\n\nobject Gate {\n    fun open(x: Int): Boolean {\n        if (x > 0) {\n            return true\n        }\n        return false\n    }\n}\n",
        pickRelative to "package m\n\nclass Pick {\n    fun first(a: String, b: String): String {\n        if (a.isEmpty()) {\n            return b\n        }\n        return a\n    }\n}\n",
    )
    private val testOf = mapOf(relative to "ATest", constantRelative to "CTest", gateRelative to "GTest", pickRelative to "PTest")
    private val allTests = testOf.values.toSet() + "BTest"

    /**
     * Builds of the result cache, each a first run as the cache mode always starts one. The full run fails the test of every file
     * that differs from the unmutated tree, except the [unbroken] ones; the git-diff selection runs everything. A cached build
     * reuses the [reusable] classes whose file is as it was on its first build and runs the rest, or, [leaky], reuses them
     * whatever changed. Each build records the tree and the trust it got.
     */
    private inner class CachedRuns(
        private val reusable: Set<String> = allTests - "ATest",
        private val failing: Set<String> = emptySet(),
        private val leaky: Boolean = false,
        private val unbroken: Set<String> = emptySet(),
        private val note: String = "run r1 at 2026-01-01T00:00:00Z, 3 runs",
        private val uncompiled: Set<String> = emptySet(),
    ) : BuildRuns {
        val trees = mutableListOf<Map<String, String>>()
        val trusts = mutableListOf<List<String>>()
        private var unmutated: Map<String, String>? = null
        private var primed: Map<String, String>? = null

        private fun tree(): Map<String, String> = testOf.keys.associateWith {
            temp.resolve(it).let { file -> if (Files.exists(file)) Files.readString(file) else "" }
        }

        private fun changed(reference: Map<String, String>): Set<String> =
            tree().filter { (path, text) -> text != reference[path] }.keys.mapNotNullTo(HashSet()) { testOf[it] }

        override fun full(): FullRun {
            val reference = unmutated ?: tree().also { unmutated = it }
            val compiled = tree().none { (path, text) -> path in uncompiled && text != reference[path] }
            return FullRun(compiled, mapOf("m:test" to TestResults(allTests, changed(reference) - unbroken)))
        }

        override fun selecting(): SelectedRun = SelectedRun(
            mapOf("m:test" to TestResults(allTests, emptySet())),
            mapOf("m:test" to SelectionRecord(allTests, "SELECTED", null, 1, allTests.size, 2)),
        )

        override fun cached(trust: List<String>): SelectedRun {
            trees += tree()
            trusts += trust
            val reference = primed ?: tree().also { primed = it }
            val reused = if (leaky) reusable else reusable - changed(reference)
            val executed = allTests - reused
            return SelectedRun(
                mapOf("m:test" to TestResults(executed, failing)),
                mapOf("m:test" to SelectionRecord(executed, "FULL", "first-run", 1, executed.size, 2, reused = reused.associateWith { note })),
            )
        }
    }

    private fun cacheHarness(runs: BuildRuns, sources: Map<String, String> = cacheSources, budget: Duration? = null): RecallHarness {
        project()
        for ((path, text) in sources) {
            val file = temp.resolve(path)
            Files.createDirectories(file.parent)
            Files.writeString(file, text)
        }
        return RecallHarness(temp, runs, seed = 4, budget = budget, modes = listOf(GitDiffMode, ResultCacheMode))
    }

    /** The file each key-input edit takes when every candidate qualifies: the first of each, the second class for the trusted edit. */
    private fun firstCandidates(planned: List<Mutant>): Map<KeyInputEdit, String> {
        val candidates = HarnessModes.keyInputCandidates(temp, planned)
        val constant = candidates[KeyInputEdit.CONSTANT]?.firstOrNull()
        val classes = candidates[KeyInputEdit.DURATION].orEmpty().filter { it != constant }
        return buildMap {
            constant?.let { put(KeyInputEdit.CONSTANT, it) }
            classes.getOrNull(0)?.let { put(KeyInputEdit.DURATION, it) }
            classes.getOrNull(1)?.let { put(KeyInputEdit.TRUSTED, it) }
        }
    }

    private fun assertSourcesRestored() {
        for ((path, text) in cacheSources) assertContentEquals(text.toByteArray(), Files.readAllBytes(temp.resolve(path)), path)
    }

    @Test
    fun `the result cache mode primes three green builds, builds on a first run and catches what the selection runs`() {
        val runs = CachedRuns()
        val harness = cacheHarness(runs)
        val inputs = firstCandidates(harness.plan())
        val run = harness.run()
        val mode = run.perMode.getValue("result-cache")
        assertEquals(emptyList(), mode.faults)
        assertEquals(emptyList(), run.mismatches)
        assertEquals(emptyList(), RecallGate.failures(run))
        assertTrue(mode.measured > 0 && mode.measured == mode.planned)
        assertEquals(ResultCachePreparation.BUILDS + mode.measured, runs.trees.size)
        assertEquals(setOf(constantRelative, gateRelative, pickRelative), inputs.values.toSet())
        val duration = inputs.getValue(KeyInputEdit.DURATION)
        val trusted = inputs.getValue(KeyInputEdit.TRUSTED)
        assertTrue(runs.trees.all { "val ${ClockedConstant.PROPERTY}: Long" in it.getValue(constantRelative) }, "${runs.trees}")
        assertTrue(runs.trees.all { ClassProperty.DURATION in it.getValue(duration) && ClassProperty.CLOCK !in it.getValue(duration) })
        assertTrue(runs.trees.all { ClassProperty.CLOCK in it.getValue(trusted) && ClassProperty.DURATION !in it.getValue(trusted) })
        val trustedClass = if (trusted == gateRelative) "m.Gate" else "m.Pick"
        assertTrue(runs.trusts.all { it == listOf(trustedClass) }, "${runs.trusts}")
        assertSourcesRestored()
    }

    @Test
    fun `an escape of the result cache names the run that recorded the class it left out`() {
        val runs = CachedRuns(reusable = setOf("ATest"), leaky = true, note = "run r7 at 2026-01-01T00:00:00Z, 4 runs")
        val run = cacheHarness(runs).run()
        val escaped = run.perMode.getValue("result-cache").score.escaped
        assertTrue(escaped.isNotEmpty())
        assertTrue(escaped.all { "ATest reused from run r7 at 2026-01-01T00:00:00Z, 4 runs" in it.observation.detail }, escaped.first().observation.detail)
        assertTrue(RecallGate.failures(run).any { it.startsWith("result-cache: escaped ") })
    }

    @Test
    fun `a result cache mode that never reused a class measured nothing and fails the gate`() {
        val run = cacheHarness(CachedRuns(reusable = emptySet())).run()
        assertTrue(run.perMode.getValue("result-cache").faults.any { "cache was never checked" in it }, "${run.perMode.getValue("result-cache").faults}")
        assertTrue(RecallGate.failures(run).isNotEmpty())
    }

    @Test
    fun `a constant mutant whose users the primed tree never reused is a fault although other classes were reused`() {
        val run = cacheHarness(CachedRuns(reusable = allTests - "ATest" - "CTest")).run()
        val faults = run.perMode.getValue("result-cache").faults
        val constantFaults = faults.filter { "the clocked constant edit was never checked" in it }
        assertTrue(constantFaults.isNotEmpty(), "$faults")
        assertTrue(constantFaults.all { it.contains("$constantRelative:") && "none of the classes it broke (CTest)" in it }, "$constantFaults")
        assertTrue(faults.none { "cache was never checked" in it || "duration-only" in it || "trusted" in it }, "$faults")
        assertTrue(RecallGate.failures(run).any { it.startsWith("result-cache: ") && "clocked constant" in it })
        assertSourcesRestored()
    }

    @Test
    fun `a duration-only or trusted class whose tests the primed tree never reused is a fault`() {
        val run = cacheHarness(CachedRuns(reusable = setOf("BTest", "CTest"))).run()
        val faults = run.perMode.getValue("result-cache").faults
        assertTrue(faults.any { "the duration-only class edit was never checked" in it }, "$faults")
        assertTrue(faults.any { "the trusted clock-reading class edit was never checked" in it }, "$faults")
        assertTrue(faults.none { "clocked constant" in it }, "$faults")
    }

    private val narrowing = Narrowing("constant lookup", "GTest", "m/src/test/kotlin/m/GTest.kt", gateRelative)

    /** The result cache mode as the corpus runs it, with [narrowing] as the only narrowing to vouch for. */
    private val narrowedMode = object : HarnessMode by ResultCacheMode {
        override fun sample(planned: List<Mutant>, environment: ModeEnvironment, ready: PreparedMode): List<Mutant> =
            ResultCacheMode.sample(planned, environment.project, ready.keyInputs, listOf(narrowing))

        override fun prepare(environment: ModeEnvironment): PreparedMode = ResultCachePreparation.of(environment, listOf(narrowing))
    }

    private fun narrowedHarness(runs: BuildRuns): RecallHarness {
        cacheHarness(runs)
        return RecallHarness(temp, runs, seed = 4, modes = listOf(GitDiffMode, narrowedMode))
    }

    @Test
    fun `a narrowed test the primed tree never reused is a fault that names the narrowing`() {
        val run = narrowedHarness(CachedRuns(reusable = allTests - "ATest" - "GTest")).run()
        val faults = run.perMode.getValue("result-cache").faults
        assertTrue("harness fault, narrowing constant lookup: GTest not reused at start, so the narrowing was never checked" in faults, "$faults")
        assertTrue(RecallGate.failures(run).any { it.startsWith("result-cache: ") && "narrowing constant lookup" in it })
    }

    @Test
    fun `a narrowed test the primed tree reused is measured with forced mutants of its target`() {
        val run = narrowedHarness(CachedRuns()).run()
        val mode = run.perMode.getValue("result-cache")
        assertEquals(emptyList(), mode.faults)
        assertTrue(mode.score.results.any { it.observation.mutant.path == gateRelative })
        assertSourcesRestored()
    }

    @Test
    fun `an edited file whose measured mutants broke nothing is a fault of its own`() {
        val run = cacheHarness(CachedRuns(unbroken = setOf("CTest"))).run()
        val faults = run.perMode.getValue("result-cache").faults
        assertEquals(
            listOf("harness fault, no measured mutant of $constantRelative broke a class, so the clocked constant edit was never checked"),
            faults,
        )
    }

    @Test
    fun `an edited file none of whose mutants compiles is a fault of its own`() {
        val run = cacheHarness(CachedRuns(uncompiled = setOf(gateRelative, pickRelative))).run()
        val faults = run.perMode.getValue("result-cache").faults
        val inputs = firstCandidates(cacheHarness(CachedRuns()).plan())
        assertEquals(
            listOf(KeyInputEdit.DURATION, KeyInputEdit.TRUSTED).map {
                "harness fault, no mutant of ${inputs.getValue(it)} compiled and applied, so the ${it.label} edit was never checked"
            },
            faults,
        )
    }

    @Test
    fun `a key-input edit without a qualifying file is a fault and says why`() {
        val sources = linkedMapOf(constantRelative to cacheSources.getValue(constantRelative))
        val run = cacheHarness(CachedRuns(), sources).run()
        val faults = run.perMode.getValue("result-cache").faults
        assertEquals(2, faults.size, "$faults")
        assertTrue(faults.all { "no file qualified for the" in it && "no service provider" in it }, "$faults")
        assertTrue(faults.any { "duration-only class" in it } && faults.any { "trusted clock-reading class" in it }, "$faults")
    }

    @Test
    fun `a run cut short by the budget does not report the edits it never reached`() {
        val run = cacheHarness(CachedRuns(), budget = Duration.ZERO).run()
        assertTrue(run.partial)
        assertTrue(run.perMode.getValue("result-cache").faults.none { "never checked" in it })
    }

    @Test
    fun `a priming build that is not green is a fault and no mutant is measured on it`() {
        val run = cacheHarness(CachedRuns(failing = setOf("ATest"))).run()
        val mode = run.perMode.getValue("result-cache")
        assertEquals(0, mode.measured)
        assertTrue(mode.faults.single().contains("priming build 1 of 3"), mode.faults.toString())
        assertSourcesRestored()
    }

    @Test
    fun `the tree is put back when a build of the result cache throws`() {
        val failing = object : BuildRuns by CachedRuns() {
            override fun cached(trust: List<String>): SelectedRun = error("build crashed")
        }
        val failure = kotlin.runCatching { cacheHarness(failing).run() }.exceptionOrNull()
        assertTrue(failure is IllegalStateException && failure.message == "build crashed", failure.toString())
        assertSourcesRestored()
    }

    @Test
    fun `rebasing a snapshot rewrites only its base commit and merge base`() {
        val text = "testimpact-incremental 1\nbase-ref=main\nbase-commit=${"a".repeat(40)}\nmerge-base=${"b".repeat(40)}\nentry=x\n"
        val rebased = String(IncrementalPreparation.rebased(mapOf("k" to text.toByteArray())).getValue("k"))
        assertEquals(text.replace("a".repeat(40), "0".repeat(40)).replace("b".repeat(40), "0".repeat(40)), rebased)
    }
}
