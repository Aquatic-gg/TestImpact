package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.fallback.FallbackFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a Test task selects after a green run with `incremental` on, and which runs write or keep the snapshot. */
class IncrementalFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @TempDir
    lateinit var cacheDir: Path

    private val ignoreRed = "tasks.withType<Test>().configureEach { ignoreFailures = providers.gradleProperty(\"ignoreRed\").isPresent }\n"

    private fun run(vararg args: String) = IncrementalFixture.run(projectDir, *args)

    private fun runAndFail(vararg args: String) = IncrementalFixture.runAndFail(projectDir, *args)

    private fun ran(task: String = "test") = IncrementalFixture.ran(projectDir, task)

    private fun snapshot(task: String = "test") = IncrementalFixture.snapshot(projectDir, task)

    private fun assertKept(expected: ByteArray) = assertContentEquals(expected, snapshot(), "the snapshot must not move")

    @Test
    fun `a second change selects only what it reaches and the report names the snapshot`() {
        IncrementalFixture.project(projectDir)
        IncrementalFixture.calc(projectDir, 2)

        val first = run("test")
        assertContains(first.output, "incremental: no snapshot, measured from the git base")
        assertEquals(setOf("app.CalcTest"), ran())
        val recorded = checkNotNull(snapshot())

        IncrementalFixture.other(projectDir, "other2")
        val second = run("test")

        assertContains(second.output, "selected 1 of 3 test classes")
        assertContains(second.output, "incremental: compared with snapshot ${IncrementalFixture.id(recorded)}")
        assertContains(second.output, "1 of 2 changed files differ, the git diff would select 2")
        assertEquals(setOf("app.OtherTest"), ran())
        val moved = checkNotNull(snapshot())
        assertFalse(recorded.contentEquals(moved), "the green run must move the snapshot")

        run("testImpactReport", "testImpactSelectTest")

        val task = IncrementalFixture.reportTask(projectDir)
        val incremental = task["incremental"] as Map<*, *>
        assertEquals("used", incremental["state"].toString().lowercase())
        assertEquals(IncrementalFixture.id(moved), (incremental["snapshot"] as Map<*, *>)["id"])
        assertEquals(2, (incremental["gitDiffSelected"] as Number).toInt())
        val text = Files.readString(projectDir.resolve("build/reports/testimpact/report.txt"))
        assertContains(text, "compared with snapshot ${IncrementalFixture.id(moved)}")
    }

    @Test
    fun `a red run keeps the snapshot and the owed full run still wins`() {
        IncrementalFixture.project(projectDir)
        val recorded = IncrementalFixture.primed(projectDir)

        IncrementalFixture.other(projectDir, "bad")
        runAndFail("test")
        assertKept(recorded)

        IncrementalFixture.other(projectDir, "other2")
        val fixed = run("test")

        assertContains(fixed.output, "snapshot ${IncrementalFixture.id(recorded)} not used (red-memory)")
        assertEquals(IncrementalFixture.all, ran())
        val moved = checkNotNull(snapshot())
        assertFalse(recorded.contentEquals(moved), "the green full run must move the snapshot")

        val next = run("test")
        assertContains(next.output, "compared with snapshot ${IncrementalFixture.id(moved)}")
    }

    @Test
    fun `a named test does not move the snapshot`() {
        IncrementalFixture.project(projectDir)
        val recorded = IncrementalFixture.primed(projectDir)
        IncrementalFixture.other(projectDir, "other2")

        run("test", "--tests", "app.OtherTest")

        assertEquals(setOf("app.OtherTest"), ran())
        assertKept(recorded)
    }

    @Test
    fun `a failure that is ignored does not move the snapshot`() {
        IncrementalFixture.project(projectDir, extra = ignoreRed)
        val recorded = IncrementalFixture.primed(projectDir)
        IncrementalFixture.other(projectDir, "bad")

        val result = run("test", "-PignoreRed")

        assertEquals(TaskOutcome.SUCCESS, result.task(":test")?.outcome, result.output)
        assertEquals(setOf("app.OtherTest"), ran())
        assertKept(recorded)
    }

    @Test
    fun `a test that kills its jvm does not move the snapshot`() {
        IncrementalFixture.project(projectDir)
        val recorded = IncrementalFixture.primed(projectDir)
        IncrementalFixture.otherCrash(projectDir)

        runAndFail("test")

        assertKept(recorded)
    }

    @Test
    fun `an up-to-date task writes no snapshot`() {
        IncrementalFixture.project(projectDir)
        IncrementalFixture.primed(projectDir)
        Files.delete(IncrementalFixture.snapshotPath(projectDir))

        val result = FallbackFixture.build(projectDir, "test")

        assertEquals(TaskOutcome.UP_TO_DATE, result.task(":test")?.outcome, result.output)
        assertNull(snapshot())
    }

    @Test
    fun `a task restored from the build cache writes no snapshot`() {
        val cache = cacheDir.toString().replace('\\', '/')
        IncrementalFixture.project(projectDir, settingsExtra = "buildCache { local { directory = file(\"$cache\") } }\n")
        IncrementalFixture.calc(projectDir, 2)
        val first = run("test", "--build-cache")
        assertEquals(TaskOutcome.SUCCESS, first.task(":test")?.outcome, first.output)
        assertNotNull(snapshot())
        Files.delete(IncrementalFixture.snapshotPath(projectDir))
        projectDir.resolve("build/test-results/test").toFile().deleteRecursively()

        val restored = FallbackFixture.build(projectDir, "test", "--build-cache")

        assertEquals(TaskOutcome.FROM_CACHE, restored.task(":test")?.outcome, restored.output)
        assertNull(snapshot())
    }

    @Test
    fun `a run that selects no test class does not move the snapshot`() {
        IncrementalFixture.project(projectDir)
        val recorded = IncrementalFixture.primed(projectDir)
        ImpactFixture.file(projectDir, "README.md", "notes\n")

        val result = run("test")

        assertContains(result.output, "selected 0 of 3 test classes")
        assertTrue(ran().isEmpty(), "no test class may run: ${ran()}")
        assertKept(recorded)
    }

    @Test
    fun `two test tasks keep separate snapshots`() {
        val suite = """
            testing {
                suites {
                    register<JvmTestSuite>("integrationTest") {
                        useJUnitJupiter("${ImpactFixture.JUPITER}")
                        dependencies { implementation(project()) }
                    }
                }
            }
        """.trimIndent() + "\n"
        IncrementalFixture.project(projectDir, extra = suite)
        ImpactFixture.file(
            projectDir, "src/integrationTest/java/app/CalcIT.java",
            ImpactFixture.test("CalcIT", "org.junit.jupiter.api.Assertions.assertTrue(new Calc().add(1, 2) >= 0);"),
        )
        FallbackFixture.primeHistory(projectDir, task = "integrationTest")
        IncrementalFixture.calc(projectDir, 2)
        run("test", "integrationTest")
        val unit = checkNotNull(snapshot("test"))
        val integration = checkNotNull(snapshot("integrationTest"))

        IncrementalFixture.calc(projectDir, -5)
        runAndFail("test", "integrationTest", "--continue")

        assertEquals(setOf("app.CalcTest"), ran("test"))
        assertEquals(setOf("app.CalcIT"), ran("integrationTest"))
        assertFalse(unit.contentEquals(snapshot("test")), "the green task must move its snapshot")
        assertContentEquals(integration, snapshot("integrationTest"), "the red task must keep its snapshot")
    }

    @Test
    fun `the gradle property and the environment variable switch the block off`() {
        IncrementalFixture.project(projectDir)
        IncrementalFixture.calc(projectDir, 2)

        val byProperty = run("test", "-PtestImpact.incremental=false")

        assertEquals(setOf("app.CalcTest"), ran())
        assertFalse(byProperty.output.contains("incremental:"), byProperty.output)
        assertFalse(Files.exists(projectDir.resolve("build/testimpact/incremental")), "no incremental state when off")

        IncrementalFixture.calc(projectDir, 3)
        val byEnvironment = IncrementalFixture.runWithEnvironment(projectDir, mapOf("TEST_IMPACT_INCREMENTAL" to "false"), "test")

        assertEquals(setOf("app.CalcTest"), ran())
        assertFalse(byEnvironment.output.contains("incremental:"), byEnvironment.output)
        assertNull(snapshot())

        IncrementalFixture.calc(projectDir, 4)
        assertContains(run("test").output, "incremental:")
    }

    @Test
    fun `with the setting off no snapshot is written and the selection is the git diff`() {
        IncrementalFixture.project(projectDir, incremental = false)
        IncrementalFixture.calc(projectDir, 2)

        val first = run("test")
        assertEquals(setOf("app.CalcTest"), ran())
        IncrementalFixture.other(projectDir, "other2")
        val second = run("test")

        assertEquals(setOf("app.CalcTest", "app.OtherTest"), ran())
        assertContains(second.output, "selected 2 of 3 test classes")
        assertFalse(first.output.contains("incremental:") || second.output.contains("incremental:"), second.output)
        assertFalse(Files.exists(projectDir.resolve("build/testimpact/incremental")), "no incremental state when off")

        run("testImpactReport", "testImpactSelectTest")
        val task = IncrementalFixture.reportTask(projectDir)
        assertTrue(task.containsKey("incremental"), "the key is always present")
        assertNull(task["incremental"])
    }
}
