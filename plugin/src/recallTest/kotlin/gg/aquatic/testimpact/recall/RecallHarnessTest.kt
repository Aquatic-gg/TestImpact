package gg.aquatic.testimpact.recall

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
            return FullRun(true, mapOf("m:test" to TestResults(setOf("ATest", "BTest"), if (fails) setOf("ATest") else emptySet())))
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
}
