package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.escalation.EscalationFixture
import gg.aquatic.testimpact.fallback.FallbackFixture
import gg.aquatic.testimpact.gradle.GitFixture
import org.gradle.testkit.runner.BuildResult
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The baseline a clean full green run at the merge base leaves in the Gradle user home, and the second checkout that
 * starts from it. Both checkouts share one TestKit directory, which is the Gradle user home of every build here.
 */
class BaselineFunctionalTest {

    @TempDir
    lateinit var temp: Path

    /**
     * One Gradle user home per test, below the build directory: the daemon of a build keeps its lock files open, so a
     * directory inside [temp] could not be deleted on Windows. `clean` removes these.
     */
    private val testKit: Path by lazy {
        Files.createDirectories(Path.of("build", "functional-testkit").toAbsolutePath()).let { Files.createTempDirectory(it, "baseline-") }
    }

    private val checkoutA: Path get() = temp.resolve("a")

    private val ignoreRed = "tasks.withType<Test>().configureEach { ignoreFailures = providers.gradleProperty(\"ignoreRed\").isPresent }\n"

    /** A committed project on `main` that has never run, so its first run is `first-run`. */
    private fun project(extra: String = ""): Path {
        IncrementalFixture.project(checkoutA, extra = extra)
        discardHistory(checkoutA)
        return checkoutA
    }

    private fun discardHistory(root: Path) {
        val state = root.resolve("build/testimpact")
        check(!Files.exists(state) || state.toFile().deleteRecursively()) { "could not remove $state" }
    }

    private fun run(root: Path, vararg args: String): BuildResult {
        EscalationFixture.clearResults(root)
        return FallbackFixture.build(root, *args, testKitDir = testKit)
    }

    private fun baselines(): List<Path> {
        val store = testKit.resolve("caches/testimpact/baseline/v1")
        if (!Files.exists(store)) return emptyList()
        return Files.walk(store).use { paths -> paths.filter { it.isRegularFile() && it.extension == "baseline" }.toList() }
    }

    private fun checkoutB(name: String): Path {
        val root = temp.resolve(name)
        GitFixture.git(checkoutA, "worktree", "add", "-q", root.toString(), "-b", name)
        return root
    }

    private fun mergeBase(): String = GitFixture.git(checkoutA, "rev-parse", "HEAD").trim()

    /** The report of what [root] would select, written without running a test so its own history stays empty. */
    private fun report(root: Path, vararg extra: String): Map<String, Any?> {
        run(root, "testImpactReport", "testImpactSelectTest", *extra)
        return IncrementalFixture.reportTask(root)
    }

    @Test
    fun `a second checkout of the repository starts from the baseline of the merge base`() {
        val a = project()
        val first = run(a, "test", "-PtestImpact.incremental=true")
        assertContains(first.output, "full: first-run")
        assertEquals(IncrementalFixture.all, IncrementalFixture.ran(a))
        val published = baselines().single()
        assertTrue(published.readText().contains("commit=${mergeBase()}"))

        // A first-run decides before any class is read, so the full run left no facts to share; a selection does.
        IncrementalFixture.calc(a, 3)
        report(a, "-PtestImpact.incremental=true")

        val b = checkoutB("feature")
        IncrementalFixture.calc(b, 2)

        val cold = run(b, "testImpactReport", "testImpactSelectTest", "--info", "-PtestImpact.incremental=true")
        assertTrue(Regex("reused [1-9]\\d* shared entries").containsMatchIn(cold.output), cold.output)
        val task = IncrementalFixture.reportTask(b)
        assertEquals("selected", task["result"])
        assertNull(task["rule"], "the baseline stands in for the history marker")
        val baseline = (task["incremental"] as Map<*, *>)["baseline"] as Map<*, *>
        assertEquals(mergeBase(), baseline["commit"])

        run(b, "test", "-PtestImpact.incremental=true")
        assertEquals(setOf("app.CalcTest"), IncrementalFixture.ran(b))
    }

    @Test
    fun `a dirty tree never publishes a baseline`() {
        val a = project()
        IncrementalFixture.calc(a, 5)

        run(a, "test", "-PtestImpact.incremental=true")

        assertTrue(baselines().isEmpty(), "a tree with changes is not the merge base")
    }

    @Test
    fun `a red run never publishes a baseline`() {
        val a = project(extra = ignoreRed)
        IncrementalFixture.other(a, "bad")
        GitFixture.commitAll(a, "bad other")
        discardHistory(a)

        run(a, "test", "-PtestImpact.incremental=true", "-PignoreRed")

        assertTrue(IncrementalFixture.ran(a).isNotEmpty())
        assertTrue(baselines().isEmpty(), "a red run verified nothing")
    }

    @Test
    fun `a partial run never publishes a baseline`() {
        val a = project()

        run(a, "test", "--tests", "app.CalcTest", "-PtestImpact.incremental=true")

        assertEquals(setOf("app.CalcTest"), IncrementalFixture.ran(a))
        assertTrue(baselines().isEmpty(), "a run of one test class verified only that class")
    }

    @Test
    fun `a baseline of another plugin version or another repository is not used`() {
        val a = project()
        run(a, "test", "-PtestImpact.incremental=true")
        val published = baselines().single()
        val original = published.readText()
        val version = Regex("(?m)^plugin=(.*)$").find(original)?.groupValues?.get(1)
        assertNotNull(version, original)
        published.writeText(original.replace("plugin=$version", "plugin=0.0.0-foreign"))

        val first = checkoutB("version")
        val refused = report(first, "-PtestImpact.incremental=true")
        assertEquals("FIRST_RUN", (refused["rule"] as Map<*, *>)["reason"])
        assertContains((refused["rule"] as Map<*, *>)["detail"].toString(), "refused: plugin-version")

        published.writeText(original)
        val repository = published.parent
        val elsewhere = repository.resolveSibling("0".repeat(64))
        Files.move(repository, elsewhere)
        assertFalse(Files.exists(repository))

        val second = checkoutB("repository")
        val missing = report(second, "-PtestImpact.incremental=true")
        assertEquals("FIRST_RUN", (missing["rule"] as Map<*, *>)["reason"])
        assertFalse((missing["rule"] as Map<*, *>)["detail"].toString().contains("refused"))
    }
}
