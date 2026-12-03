package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assumptions.assumeFalse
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

    private fun runner(vararg args: String): GradleRunner = GradleRunner.create()
        .withProjectDir(projectDir.toFile())
        .withPluginClasspath()
        .withArguments(args.toList() + listOf("--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace"))
        .forwardOutput()

    private fun run(autoForks: Boolean, workers: Int = 2, vararg more: String): BuildResult = runner(
        "cleanTest", "test", "-PtestImpact=full", "-PtestImpact.autoForks=$autoForks", "--max-workers=$workers", "--info", *more,
    ).build()

    private fun fixture(vararg classes: String, lock: Boolean = false) {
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

                /** Held for 3 s by whoever creates the file first; a second JVM meeting it fails at once. */
                static void exclusive(String name) throws Exception {
                    Path lock = Path.of("build", "lock");
                    Files.createDirectories(lock.getParent());
                    try {
                        Files.createFile(lock);
                    } catch (java.nio.file.FileAlreadyExistsException e) {
                        throw new AssertionError(name + " met the lock of another JVM");
                    }
                    try {
                        record(name);
                        Thread.sleep(3000);
                    } finally {
                        Files.deleteIfExists(lock);
                    }
                }
            }
            """.trimIndent() + "\n",
        )
        for (name in classes) {
            val body = if (lock && name.startsWith("Lock")) "Workers.exclusive(\"$name\");" else "Workers.record(\"$name\"); Thread.sleep(1500);"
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

    /** The plugin leaves forks to the idle cores; a busy machine, such as one running the whole suite, proves nothing here. */
    private fun needIdleCores(result: BuildResult) =
        assumeFalse(result.output.contains("(no-free-cores)"), "the machine had no idle core to fork onto")

    @Test
    fun `with the setting on and a history the classes run in two forks`() {
        needTwoCores()
        fixture("PlainA", "PlainB", "PlainC", "PlainD")
        history(2, *even())

        val result = run(autoForks = true)

        needIdleCores(result)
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
        fixture("LockA", "LockB", "PlainC", "PlainD", lock = true)
        history(2, "LockA" to 10_000L, "LockB" to 10_000L, "PlainC" to 10_000L, "PlainD" to 10_000L)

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
        assertEquals(1, named.size, named.toString())
        assertTrue(named.single().startsWith("app.Lock"))

        val later = run(autoForks = true)
        assertContains(later.output, "(not-fork-safe)")
        assertEquals(1, workerIds().size)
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
        needIdleCores(second)
        assertEquals(2, workerIds().size)
    }
}
