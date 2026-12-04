package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.gradle.GitFixture
import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.tooling.BuildCancelledException
import org.gradle.tooling.GradleConnector
import org.gradle.util.GradleVersion
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import kotlin.io.path.isRegularFile
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `testImpactBaseline` through TestKit: the plugin comes from the staged repository, because the nested build is a separate
 * Gradle process that resolves it itself. The nested build starts from the launcher jar of the real distribution.
 */
class BaselineRunnerFunctionalTest {

    @TempDir
    lateinit var temp: Path

    /** One Gradle user home per test below the build directory: the daemon of a build keeps its lock files open on Windows. */
    private val testKit: Path by lazy {
        Files.createDirectories(Path.of("build", "functional-testkit").toAbsolutePath()).let { Files.createTempDirectory(it, "runner-") }
    }

    private val repository: Path get() = temp.resolve("repo")

    private val scratch: Path get() = temp.resolve("repo.testimpact-baseline")

    private fun project(redInB: Boolean = false, holdMarker: Path? = null): Path {
        val staging = Path.of(property("testimpact.stagingRepository"))
        val version = property("testimpact.version")
        assertTrue(Files.isDirectory(staging), "the staged repository $staging does not exist; run publishDryRun first")
        val root = repository
        ImpactFixture.file(
            root, "settings.gradle.kts",
            """
            pluginManagement {
                repositories {
                    maven { url = uri("${staging.toUri()}") }
                    gradlePluginPortal()
                }
            }

            rootProject.name = "fixture"
            dependencyResolutionManagement { repositories { mavenCentral() } }
            include("a", "b")
            """.trimIndent() + "\n",
        )
        ImpactFixture.file(root, ".gitignore", "build/\n.gradle/\n.kotlin/\n")
        ImpactFixture.file(root, "gradle.properties", "org.gradle.caching=true\n")
        ImpactFixture.file(root, "build.gradle.kts", "plugins {\n    id(\"gg.aquatic.testimpact\") version \"$version\" apply false\n}\n")
        for (module in listOf("a", "b")) {
            ImpactFixture.file(
                root, "$module/build.gradle.kts",
                """
                plugins {
                    `java-library`
                    id("gg.aquatic.testimpact")
                }

                testing { suites { named<JvmTestSuite>("test") { useJUnitJupiter("${ImpactFixture.JUPITER}") } } }
                """.trimIndent() + "\n",
            )
            ImpactFixture.file(root, "$module/src/main/java/app/Calc.java", ImpactFixture.calc(1))
            val body = if (holdMarker != null && module == "a") holdBody(holdMarker) else if (redInB && module == "b") "org.junit.jupiter.api.Assertions.fail(\"red\");" else "new Calc().add(1, 2);"
            ImpactFixture.file(root, "$module/src/test/java/app/CalcTest.java", ImpactFixture.test("CalcTest", body))
        }
        GitFixture.init(root)
        return root
    }

    /** A test that says it is running, then waits to be killed. */
    private fun holdBody(marker: Path): String {
        val path = marker.toString().replace('\\', '/')
        return "try { java.nio.file.Files.writeString(java.nio.file.Path.of(\"$path\"), \"x\"); Thread.sleep(600000); } " +
            "catch (InterruptedException | java.io.IOException e) { }"
    }

    private fun gradle(root: Path, vararg args: String): GradleRunner =
        GradleRunner.create().withProjectDir(root.toFile()).withTestKitDir(testKit.toFile())
            .withArguments(args.toList() + listOf("--warning-mode=fail", "--no-watch-fs", "--stacktrace")).forwardOutput()

    private fun build(root: Path, vararg args: String): BuildResult = gradle(root, *args).build()

    private fun commit(root: Path): String = GitFixture.git(root, "rev-parse", "main").trim()

    private fun baselines(): List<Path> {
        val store = testKit.resolve("caches/testimpact/baseline/v1")
        if (!Files.exists(store)) return emptyList()
        return Files.walk(store).use { paths -> paths.filter { it.isRegularFile() && it.fileName.toString().endsWith(".baseline") }.toList() }
    }

    private fun worktrees(root: Path): List<String> =
        GitFixture.git(root, "worktree", "list", "--porcelain").lines().filter { it.startsWith("worktree ") }

    private fun assertScratchGone(root: Path) {
        assertFalse(Files.exists(scratch), "the scratch worktree $scratch is still there")
        assertEquals(1, worktrees(root).size, worktrees(root).toString())
        val store = testKit.resolve("caches/testimpact/baseline")
        if (Files.isDirectory(store)) {
            val locks = Files.list(store).use { paths -> paths.filter { it.fileName.toString().endsWith(".lock") }.toList() }
            assertTrue(locks.size <= 1, "more than one runner lock: $locks")
        }
    }

    private fun occurrences(text: String, needle: String): Int = text.windowed(needle.length).count { it == needle }

    @Test
    fun `the task publishes the baseline of the tip once and a new worktree starts from it`() {
        val root = project()
        val tip = commit(root)

        val first = build(root, "testImpactBaseline", "--configuration-cache")

        assertEquals(2, baselines().size, "a:test and b:test")
        assertTrue(baselines().all { it.fileName.toString().endsWith("-$tip.baseline") })
        assertEquals(1, occurrences(first.output, "TestImpact: baseline of $tip"), "one nested build for the two projects")
        assertContains(first.output, "2 written, 0 unchanged")
        assertScratchGone(root)

        val second = build(root, "testImpactBaseline", "--configuration-cache")
        assertContains(second.output, "nothing written")
        assertScratchGone(root)

        val linked = temp.resolve("feature")
        GitFixture.git(root, "worktree", "add", "-q", "-b", "feature", linked.toString(), "main")
        val lookup = build(linked, "test", "--info", "-PtestImpact=auto", "-PtestImpact.incremental=true")
        assertContains(lookup.output, "baseline $tip")
        assertFalse(lookup.output.contains("full: first-run"), lookup.output)
    }

    @Test
    fun `a dirty invoking checkout stays as it was and a build cache does not stop the baseline`() {
        val root = project()
        val tip = commit(root)
        build(root, "test", "-PtestImpact=auto", "-PtestImpact.incremental=true")
        assertEquals(2, baselines().size)
        assertTrue(testKit.resolve("caches/testimpact/baseline").toFile().deleteRecursively())
        Files.writeString(root.resolve("a/src/main/java/app/Calc.java"), ImpactFixture.calc(7))
        Files.writeString(root.resolve("untracked.txt"), "keep\n")
        val status = GitFixture.git(root, "status", "--porcelain")
        val head = GitFixture.git(root, "rev-parse", "HEAD")

        build(root, "testImpactBaseline")

        assertEquals(2, baselines().size)
        assertTrue(baselines().all { it.fileName.toString().endsWith("-$tip.baseline") })
        assertEquals(status, GitFixture.git(root, "status", "--porcelain"))
        assertEquals(head, GitFixture.git(root, "rev-parse", "HEAD"))
        assertEquals("keep\n", Files.readString(root.resolve("untracked.txt")))
        assertEquals(ImpactFixture.calc(7), Files.readString(root.resolve("a/src/main/java/app/Calc.java")))
        assertEquals("main", GitFixture.git(root, "branch", "--list").trim().removePrefix("* "))
        assertScratchGone(root)
    }

    @Test
    fun `a red test on the base commit fails the task and keeps only the baselines of green modules`() {
        val root = project(redInB = true)

        val result = gradle(root, "testImpactBaseline").buildAndFail()

        assertContains(result.output, "failed (exit")
        // Gradle stops at the red module; the green module that ran before it keeps its own valid baseline, the red one has none.
        assertTrue(baselines().size < 2, "the red module must not have a baseline: ${baselines()}")
        assertContains(result.output, if (baselines().isEmpty()) "no baseline written" else "kept")
        assertScratchGone(root)
    }

    @Test
    fun `cancelling the outer build removes the scratch worktree, unlists it and writes no baseline`() {
        val marker = temp.resolve("running.marker")
        val root = project(holdMarker = marker)
        val source = GradleConnector.newCancellationTokenSource()
        val output = java.io.ByteArrayOutputStream()

        GradleConnector.newConnector().forProjectDirectory(root.toFile()).useGradleUserHomeDir(testKit.toFile())
            .useGradleVersion(GradleVersion.current().version)
            .connect()
            .use { connection ->
                val build = CompletableFuture.runAsync {
                    connection.newBuild().forTasks("testImpactBaseline").withArguments("--no-watch-fs")
                        .withCancellationToken(source.token()).setStandardOutput(output).setStandardError(output).run()
                }
                val deadline = System.nanoTime() + java.time.Duration.ofMinutes(5).toNanos()
                while (!Files.exists(marker) && !build.isDone && System.nanoTime() < deadline) Thread.sleep(200)
                assertTrue(Files.exists(marker), "the nested test never started: $output")
                assertTrue(Files.isDirectory(scratch), "the scratch worktree is there while the nested build runs")

                source.cancel()
                val failure = assertFailsWith<ExecutionException> { build.get(2, java.util.concurrent.TimeUnit.MINUTES) }
                assertTrue(failure.cause is BuildCancelledException, "${failure.cause}: $output")
            }

        // The killed nested build may hold files for a moment on Windows; the runner retries, the test waits for the rest.
        val gone = System.nanoTime() + java.time.Duration.ofSeconds(60).toNanos()
        while ((Files.exists(scratch) || worktrees(root).size != 1) && System.nanoTime() < gone) Thread.sleep(500)
        assertFalse(
            Files.exists(scratch),
            "the scratch worktree is still there; worktrees ${worktrees(root)}; build output: $output",
        )
        assertScratchGone(root)
        assertTrue(baselines().isEmpty(), "a cancelled run must not leave a baseline: ${baselines()}")
    }

    private fun property(name: String): String =
        requireNotNull(System.getProperty(name)?.takeIf { it.isNotBlank() }) { "$name is not set; run the test through :plugin:functionalTest" }
}
