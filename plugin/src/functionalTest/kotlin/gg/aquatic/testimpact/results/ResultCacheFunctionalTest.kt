package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a Test task skips with `resultCache` on, which builds record the classes, and what never counts as green. */
class ResultCacheFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @TempDir
    lateinit var sideDir: Path

    private val library: Path by lazy { sideDir.resolve("fixture-library.jar") }

    private fun prepare(
        jvmArg: String = "-Dresult.fixture=1",
        exclude: String = "app.Nothing1",
        clock: Boolean = false,
        incremental: Boolean = false,
        resultCache: Boolean = true,
        production: String? = null,
        fixture: String? = null,
    ) {
        ResultCacheFixture.library(library, 1)
        ResultCacheFixture.project(projectDir, library, jvmArg, exclude, clock, incremental, resultCache, production, fixture)
        ResultCacheFixture.commit(projectDir)
    }

    private val trustClock = "-PtestImpact.resultCacheTrust=clock"

    private fun everything() = ResultCacheFixture.all + ResultCacheFixture.STAMP_TEST

    private fun greenWith(times: Int, expected: Set<String>, vararg args: String) = repeat(times) { round ->
        val result = ResultCacheFixture.run(projectDir, *args)
        assertEquals(expected, ResultCacheFixture.ran(projectDir), "build ${round + 1}: ${result.output}")
    }

    @Test
    fun `a production class that reads the clock keeps its test running and the report names it`() {
        prepare(production = "System.currentTimeMillis()")
        greenWith(3, everything())

        ResultCacheFixture.run(projectDir)

        assertEquals(setOf(ResultCacheFixture.STAMP_TEST), ResultCacheFixture.ran(projectDir))
        val cache = assertNotNull(ResultCacheFixture.reportCache(projectDir))
        val first = (cache["tainting"] as List<*>).first() as Map<*, *>
        assertEquals("app.Stamp", first["class"])
        assertEquals("nondeterministic", first["reason"])
        assertEquals(listOf("clock"), first["groups"])
    }

    @Test
    fun `a testFixtures helper that reads a duration keeps its test running and the report names the helper`() {
        prepare(fixture = "System.nanoTime()")
        greenWith(3, ResultCacheFixture.all + ResultCacheFixture.HELPER_TEST)

        ResultCacheFixture.run(projectDir)

        assertEquals(setOf(ResultCacheFixture.HELPER_TEST), ResultCacheFixture.ran(projectDir))
        val cache = assertNotNull(ResultCacheFixture.reportCache(projectDir))
        val first = (cache["tainting"] as List<*>).first() as Map<*, *>
        assertEquals("app.Helper", first["class"])
        assertEquals("nondeterministic", first["reason"])
        assertEquals(listOf("duration"), first["groups"])
    }

    @Test
    fun `vouching for the clock lets the test above a production clock read be reused`() {
        prepare(production = "System.currentTimeMillis()")
        greenWith(3, everything(), trustClock)

        ResultCacheFixture.run(projectDir, trustClock)

        assertEquals(emptySet(), ResultCacheFixture.ran(projectDir))
    }

    @Test
    fun `a production duration read does not keep its test from being reused`() {
        prepare(production = "System.nanoTime()")
        greenWith(3, everything())

        ResultCacheFixture.run(projectDir)

        assertEquals(emptySet(), ResultCacheFixture.ran(projectDir))
    }

    @Test
    fun `withdrawing the trust between builds with the configuration cache makes the class run again`() {
        prepare(production = "System.currentTimeMillis()")
        greenWith(3, everything(), trustClock)

        ResultCacheFixture.run(projectDir)

        assertEquals(setOf(ResultCacheFixture.STAMP_TEST), ResultCacheFixture.ran(projectDir))
    }

    /** Rewrites the build with other inputs; the working tree then differs from the commit only in those. */
    private fun rewrite(
        jvmArg: String = "-Dresult.fixture=1",
        exclude: String = "app.Nothing1",
        clock: Boolean = false,
    ) = ResultCacheFixture.project(projectDir, library, jvmArg, exclude, clock)

    private fun green(times: Int, expected: Set<String> = ResultCacheFixture.all, root: Path = projectDir) = repeat(times) { round ->
        val result = ResultCacheFixture.run(root)
        assertEquals(expected, ResultCacheFixture.ran(root), "build ${round + 1}: ${result.output}")
    }

    private fun assertRuns(expected: Set<String>, what: String) {
        val result = ResultCacheFixture.run(projectDir)
        assertEquals(expected, ResultCacheFixture.ran(projectDir), "$what: ${result.output}")
    }

    @Test
    fun `a class that passed in three builds is skipped and the report names the run`() {
        prepare()
        green(3)

        ResultCacheFixture.run(projectDir)

        assertEquals(emptySet(), ResultCacheFixture.ran(projectDir))
        assertEquals("testimpact-selection 1\nempty\n", ResultCacheFixture.selection(projectDir).replace("\r\n", "\n"))
        val cache = assertNotNull(ResultCacheFixture.reportCache(projectDir))
        assertEquals("reused", cache["state"])
        val reused = cache["reused"] as List<*>
        assertEquals(ResultCacheFixture.all, reused.map { (it as Map<*, *>)["className"] }.toSet())
        for (entry in reused.map { it as Map<*, *> }) {
            assertEquals(3, (entry["runs"] as Number).toInt())
            assertTrue(entry["run"].toString().isNotBlank(), "the report must name the reused build")
            assertTrue(entry["at"].toString().isNotBlank())
        }
    }

    @Test
    fun `a class that passed in only two builds still runs`() {
        prepare()
        green(1)

        assertRuns(ResultCacheFixture.all, "one earlier build is not enough")

        val cache = assertNotNull(ResultCacheFixture.reportCache(projectDir))
        assertEquals("none", cache["state"])
        assertEquals(2, (cache["misses"] as Number).toInt())
        val missed = (cache["missed"] as List<*>).map { it as Map<*, *> }
        assertEquals(ResultCacheFixture.all, missed.map { it["class"] }.toSet())
        assertTrue(missed.all { it["reason"] == "few-runs" && (it["runs"] as Number).toInt() == 2 }, "$missed")
    }

    @Test
    fun `a class whose key changed names no-entry in the report and the others few-runs`() {
        prepare()
        green(1)
        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))

        val cache = assertNotNull(ResultCacheFixture.reportCache(projectDir))

        val missed = (cache["missed"] as List<*>).map { it as Map<*, *> }.associateBy { it["class"] }
        assertEquals("no-entry", missed.getValue("app.CalcTest")["reason"])
        assertFalse(missed.getValue("app.CalcTest").containsKey("runs"))
        assertEquals("few-runs", missed.getValue("app.OtherTest")["reason"])
        assertEquals(1, (missed.getValue("app.OtherTest")["runs"] as Number).toInt())
    }

    @Test
    fun `a change of the closure, a library, a jvm argument or the filter runs the class`() {
        prepare()
        green(3)

        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(2))
        assertRuns(setOf("app.CalcTest"), "a changed class of the closure")
        ImpactFixture.file(projectDir, "src/main/java/app/Calc.java", ImpactFixture.calc(1))
        assertRuns(emptySet(), "the closure is back to a key with a green history")

        ResultCacheFixture.library(library, 2)
        assertRuns(ResultCacheFixture.all, "another library")
        ResultCacheFixture.library(library, 1)
        assertRuns(emptySet(), "the library is back")

        rewrite(jvmArg = "-Dresult.fixture=2")
        assertRuns(ResultCacheFixture.all, "another jvm argument")
        rewrite()
        assertRuns(emptySet(), "the jvm argument is back")

        rewrite(exclude = "app.Nothing2")
        assertRuns(ResultCacheFixture.all, "another test filter")
        rewrite()
        assertRuns(emptySet(), "the filter is back")
    }

    @Test
    fun `a class that reads the clock is never skipped`() {
        prepare(clock = true)
        val clockTest = setOf("app.ClockTest")
        repeat(4) { round ->
            val result = ResultCacheFixture.run(projectDir)
            val expected = if (round < 3) ResultCacheFixture.all + clockTest else clockTest
            assertEquals(expected, ResultCacheFixture.ran(projectDir), "round ${round + 1}: ${result.output}")
        }

        val cache = assertNotNull(ResultCacheFixture.reportCache(projectDir))
        assertEquals("reused", cache["state"])
        val unkeyed = (cache["notCacheable"] as List<*>).single() as Map<*, *>
        assertEquals("nondeterministic", unkeyed["reason"])
        assertEquals(1, (unkeyed["count"] as Number).toInt())
    }

    @Test
    fun `a class that failed once is not skipped while its mark lasts`() {
        prepare()
        green(3)

        ResultCacheFixture.other(projectDir, "bad")
        ResultCacheFixture.runAndFail(projectDir)
        ResultCacheFixture.other(projectDir, "other")
        val owed = ResultCacheFixture.run(projectDir)
        assertEquals(ResultCacheFixture.all, ResultCacheFixture.ran(projectDir), "the owed full run: ${owed.output}")

        assertRuns(setOf("app.OtherTest"), "the key of OtherTest has three green builds, but the class failed lately")

        val cache = assertNotNull(ResultCacheFixture.reportCache(projectDir))
        assertEquals(1, (cache["blocked"] as Number).toInt())
        assertEquals(listOf("app.CalcTest"), (cache["reused"] as List<*>).map { (it as Map<*, *>)["className"] })
    }

    @Test
    fun `a second worktree of the repository reuses the entries`() {
        prepare()
        green(3)
        val worktree = sideDir.resolve("second-worktree")
        GitFixture.git(projectDir, "worktree", "add", "-q", "-b", "second", worktree.toString())

        val result = ResultCacheFixture.run(worktree)

        assertEquals(emptySet(), ResultCacheFixture.ran(worktree), result.output)
        assertEquals(
            setOf("app.CalcTest", "app.OtherTest"),
            (assertNotNull(ResultCacheFixture.reportCache(worktree))["reused"] as List<*>).map { (it as Map<*, *>)["className"] }.toSet(),
        )
    }

    @Test
    fun `a corrupt entry and a foreign entry give one warning and a normal run`() {
        prepare()
        ResultCacheFixture.run(projectDir)
        val entries = ResultCacheFixture.greenEntries(projectDir)
        assertEquals(2, entries.size, "one green entry per class")
        Files.writeString(entries[0], "this is not an entry\n")
        Files.writeString(
            entries[1],
            "testimpact-result 1 ${"0".repeat(64)}\nruns=3\nrun=foreign\nat=2026-12-01T00:00:00Z\ntask=:test\n",
        )

        val result = ResultCacheFixture.run(projectDir)

        assertEquals(ResultCacheFixture.all, ResultCacheFixture.ran(projectDir), result.output)
        assertEquals(1, Regex("ignoring the store entry").findAll(result.output).count(), result.output)
        assertTrue("affected classes run normally" in result.output, result.output)
    }

    @Test
    fun `with the setting off the selection is the one of a build without the cache`() {
        prepare()
        val off = "-PtestImpact.resultCache=false"
        ResultCacheFixture.run(projectDir, off)
        val before = ResultCacheFixture.selection(projectDir)
        assertEquals(ResultCacheFixture.all, ResultCacheFixture.ran(projectDir))
        green(3)

        val result = ResultCacheFixture.run(projectDir, off)

        assertEquals(ResultCacheFixture.all, ResultCacheFixture.ran(projectDir), result.output)
        assertEquals(before, ResultCacheFixture.selection(projectDir))
        assertNull(ResultCacheFixture.reportCache(projectDir, off))
        assertFalse("result cache" in result.output, result.output)
    }

    @Test
    fun `an inherited environment variable is neither a configuration cache input nor part of the keys`() {
        prepare()
        val variable = "TESTIMPACT_FIXTURE_INHERITED"
        ResultCacheFixture.runWithEnvironment(projectDir, variable, "a")
        val keys = ResultCacheFixture.greenEntries(projectDir).map { it.fileName.toString() }
        assertEquals(2, keys.size)

        val second = ResultCacheFixture.runWithEnvironment(projectDir, variable, "b")
        val third = ResultCacheFixture.runWithEnvironment(projectDir, variable, "c")

        assertTrue("Reusing configuration cache" in second.output, second.output)
        assertTrue("Reusing configuration cache" in third.output, third.output)
        assertEquals(keys, ResultCacheFixture.greenEntries(projectDir).map { it.fileName.toString() })

        val fourth = ResultCacheFixture.runWithEnvironment(projectDir, variable, "d")

        assertTrue("Reusing configuration cache" in fourth.output, fourth.output)
        assertEquals(emptySet(), ResultCacheFixture.ran(projectDir), fourth.output)
    }

    @Test
    fun `a run that reused a class writes no history marker and no snapshot`() {
        prepare(clock = true, incremental = true)
        val everything = ResultCacheFixture.all + "app.ClockTest"
        green(1, everything)
        assertTrue(Files.exists(ResultCacheFixture.historyMarker(projectDir)), "a full run writes the marker")
        assertTrue(Files.exists(ResultCacheFixture.snapshot(projectDir)), "a green run writes the snapshot")
        green(2, everything)

        val reused = ResultCacheFixture.run(projectDir)

        assertEquals(setOf("app.ClockTest"), ResultCacheFixture.ran(projectDir), reused.output)
        assertFalse(Files.exists(ResultCacheFixture.historyMarker(projectDir)), "no full run was verified")
        assertFalse(Files.exists(ResultCacheFixture.snapshot(projectDir)), "the tree was not verified by a run that skipped classes")
    }
}
