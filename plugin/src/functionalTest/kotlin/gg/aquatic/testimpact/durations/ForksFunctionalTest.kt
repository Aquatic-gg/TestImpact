package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `autoForks` turns a recorded duration file into a fork count. The fixture classes record the Gradle worker that ran
 * them, so the number of test JVMs is read from the files they leave in `build/workers`.
 */
class ForksFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    private val durations: Path get() = projectDir.resolve("build/testimpact/durations/test.txt")

    /** The idle cores are fixed, so the load of the machine running the suite cannot change the fork count. */
    private val freeCores = "-D${ApplyForks.FREE_CORES_PROPERTY}=2"

    private fun runner(vararg args: String): GradleRunner {
        clearWorkers()
        return GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments(args.toList() + listOf(freeCores, "--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace"))
            .forwardOutput()
    }

    private fun clearWorkers() {
        val dir = projectDir.resolve("build/workers")
        if (Files.isDirectory(dir)) Files.list(dir).use { files -> files.toList().forEach(Files::delete) }
    }

    private fun run(autoForks: Boolean, workers: Int = 2, vararg more: String): BuildResult = runner(
        "cleanTest", "test", "-PtestImpact=full", "-PtestImpact.autoForks=$autoForks", "--max-workers=$workers", "--info", *more,
    ).build()

    private fun fixture(vararg classes: String, pair: Boolean = false) {
        ImpactFixture.file(projectDir, "settings.gradle.kts", "rootProject.name = \"fixture\"\n")
        ImpactFixture.file(projectDir, ".gitignore", "build/\n.gradle/\n.kotlin/\n")
        ImpactFixture.file(
            projectDir, "build.gradle.kts",
            """
            plugins {
                `java-library`
                id("gg.aquatic.testimpact")
            }

            repositories { mavenCentral() }

            testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("${ImpactFixture.JUPITER}") } } }
            """.trimIndent() + "\n",
        )
        ImpactFixture.file(
            projectDir, "src/test/java/app/Workers.java",
            """
            package app;

            import java.nio.file.Files;
            import java.nio.file.Path;

            final class Workers {
                static void record(String name) throws Exception {
                    Path dir = Path.of("build", "workers");
                    Files.createDirectories(dir);
                    Files.writeString(dir.resolve(name), System.getProperty("org.gradle.test.worker", "none"));
                }

                /** Fails when the class `other` ran in another test JVM; waits at most 5 s for its record, never in a single JVM. */
                static void sameJvmAs(String name, String other) throws Exception {
                    record(name);
                    Path file = Path.of("build", "workers", other);
                    long end = System.nanoTime() + 5_000_000_000L;
                    while (!Files.exists(file) && System.nanoTime() < end) Thread.sleep(50);
                    if (Files.exists(file) && !Files.readString(file).equals(System.getProperty("org.gradle.test.worker", "none"))) {
                        throw new AssertionError(name + " ran in another JVM than " + other);
                    }
                    Thread.sleep(1500);
                }
            }
            """.trimIndent() + "\n",
        )
        for (name in classes) {
            val body = if (pair && name == "PairB") "Workers.sameJvmAs(\"PairB\", \"PairA\");" else "Workers.record(\"$name\"); Thread.sleep(1500);"
            ImpactFixture.file(
                projectDir, "src/test/java/app/$name.java",
                "package app;\n\nimport org.junit.jupiter.api.Test;\n\nclass $name {\n    @Test\n    void runs() throws Exception {\n        $body\n    }\n}\n",
            )
        }
        GitFixture.init(projectDir)
    }

    private fun history(run: Int, vararg millis: Pair<String, Long>, forks: Int = 1, forkedRed: Int = 0, singleGreen: Int = 0) {
        val lines = millis.joinToString("") { (name, ms) ->
            "app.$name\t$ms\tgreen\t$run\t$forks\t1\t$ms\t$ms\t$forkedRed\t$singleGreen\n"
        }
        Files.createDirectories(durations.parent)
        Files.writeString(durations, "testimpact-durations 2\nrun=$run\n$lines")
    }

    private fun even() = arrayOf("PlainA" to 10_000L, "PlainB" to 10_000L, "PlainC" to 10_000L, "PlainD" to 10_000L)

    private fun workerIds(): Set<String> = executed().values.toSet()

    private fun executed(): Map<String, String> {
        val dir = projectDir.resolve("build/workers")
        if (!Files.isDirectory(dir)) return emptyMap()
        return Files.list(dir).use { files -> files.toList().associate { it.fileName.toString() to Files.readString(it) } }
    }

    private fun needTwoCores() = assumeTrue(Runtime.getRuntime().availableProcessors() >= 2, "needs at least two cores")

    @Test
    fun `with the setting on and a history the classes run in two forks`() {
        needTwoCores()
        fixture("PlainA", "PlainB", "PlainC", "PlainD")
        history(2, *even())

        val result = run(autoForks = true)

        assertEquals(2, workerIds().size, result.output)
        assertContains(result.output, "(computed)")
    }

    @Test
    fun `the executed classes are the same with the setting on and off`() {
        needTwoCores()
        fixture("PlainA", "PlainB", "PlainC", "PlainD")
        history(2, *even())

        run(autoForks = true)
        val on = executed().keys
        Files.walk(projectDir.resolve("build/workers")).use { paths -> paths.filter { Files.isRegularFile(it) }.forEach(Files::delete) }
        run(autoForks = false)

        assertEquals(setOf("PlainA", "PlainB", "PlainC", "PlainD"), on)
        assertEquals(on, executed().keys)
    }

    @Test
    fun `with the setting off the task keeps one fork`() {
        fixture("PlainA", "PlainB", "PlainC", "PlainD")
        history(2, *even())

        run(autoForks = false)

        assertEquals(1, workerIds().size)
    }

    @Test
    fun `without a duration file the task keeps one fork`() {
        fixture("PlainA", "PlainB")

        val result = run(autoForks = true)

        assertEquals(1, workerIds().size)
        assertContains(result.output, "no duration history yet")
    }

    @Test
    fun `a long pole keeps one fork and the log says so`() {
        fixture("PlainA", "PlainB", "PlainC", "PlainD")
        history(2, "PlainA" to 60_000L, "PlainB" to 5_000L, "PlainC" to 5_000L, "PlainD" to 5_000L)

        val result = run(autoForks = true)

        assertEquals(1, workerIds().size)
        assertContains(result.output, "(long-pole-bound)")
    }

    @Test
    fun `a task that sets its own forks keeps them`() {
        needTwoCores()
        fixture("PlainA", "PlainB", "PlainC", "PlainD")
        history(2, *even())
        Files.writeString(projectDir.resolve("build.gradle.kts"), Files.readString(projectDir.resolve("build.gradle.kts")) + "tasks.test { maxParallelForks = 2 }\n")

        val result = run(autoForks = true)

        assertEquals(2, workerIds().size)
        assertContains(result.output, "(own-setting)")
    }

    @Test
    fun `one worker gives one test JVM`() {
        fixture("PlainA", "PlainB", "PlainC", "PlainD")
        history(2, *even())

        run(autoForks = true, workers = 1)

        assertEquals(1, workerIds().size)
    }

    @Test
    fun `a class that fails only forked is rechecked alone and then keeps the own count`() {
        needTwoCores()
        fixture("PairA", "PairB", "PlainC", "PlainD", pair = true)
        history(2, "PairA" to 10_000L, "PairB" to 10_000L, "PlainC" to 10_000L, "PlainD" to 10_000L)

        val forked = runner(
            "cleanTest", "test", "-PtestImpact=full", "-PtestImpact.autoForks=true", "--max-workers=2", "--info",
        ).buildAndFail()
        assertContains(forked.output, "(computed)")
        val afterRed = DurationFile.read(durations) as DurationRead.Known
        assertTrue(afterRed.entries.values.any { it.forkedRedRun == afterRed.run }, "a forked red must be recorded")

        val recheck = run(autoForks = true)
        assertContains(recheck.output, "(recheck)")
        val afterGreen = DurationFile.read(durations) as DurationRead.Known
        val named = ForkSafety.notForkSafe(afterGreen)
        assertEquals(listOf("app.PairB"), named)

        val later = run(autoForks = true)
        assertContains(later.output, "(not-fork-safe)")
        assertEquals(1, workerIds().size)
    }

    @Test
    fun `a fresh JVM per class on one fork records one fork and no forked red`() {
        fixture("PlainA", "PlainB", "PlainC")
        ImpactFixture.file(
            projectDir, "src/test/java/app/RedD.java",
            "package app;\n\nimport org.junit.jupiter.api.Test;\n\nclass RedD {\n    @Test\n    void fails() {\n        throw new AssertionError(\"red\");\n    }\n}\n",
        )
        Files.writeString(
            projectDir.resolve("build.gradle.kts"),
            Files.readString(projectDir.resolve("build.gradle.kts")) + "tasks.test { forkEvery = 1; maxParallelForks = 1 }\n",
        )
        val args = arrayOf("cleanTest", "test", "-PtestImpact=full", "-PtestImpact.autoForks=true", "--max-workers=2", "--info")

        runner(*args).buildAndFail()
        runner(*args).buildAndFail()
        val recorded = DurationFile.read(durations) as DurationRead.Known
        val red = recorded.entries.getValue("app.RedD")

        assertEquals(DurationResult.RED, red.result)
        assertEquals(1, red.forks)
        assertEquals(0, red.forkedRedRun)
        assertTrue(ForkSafety.notForkSafe(recorded).isEmpty())
        val third = runner(*args).buildAndFail()
        // only the three green classes record a worker id; forkEvery = 1 gives each its own JVM
        assertEquals(3, workerIds().size, third.output)
        assertFalse(third.output.contains("(recheck)"))
        assertFalse(third.output.contains("(not-fork-safe)"))
    }

    @Test
    fun `the configuration cache is reused and the fork count still follows the history`() {
        needTwoCores()
        fixture("PlainA", "PlainB", "PlainC", "PlainD")
        history(2, *even())

        run(autoForks = true)
        history(2, *even())
        val second = run(autoForks = true)

        assertContains(second.output, "Reusing configuration cache")
        assertFalse(second.output.contains("Calculating task graph"))
        assertEquals(2, workerIds().size)
    }
}
