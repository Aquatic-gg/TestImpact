package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome.State
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class BaselinePreparationTest {

    @TempDir
    lateinit var temp: Path

    private val kit: Path get() = temp.resolve("project-baseline-kit")
    private val worktree: Path get() = temp.resolve("project-baseline")

    private fun project(): Path {
        val project = temp.resolve("project")
        Files.createDirectories(project)
        Files.writeString(project.resolve("A.java"), "class A {}\n")
        RecallGit.run(project, "init", "-q", "-b", "main")
        RecallGit.run(project, "add", "-A")
        RecallGit.run(project, "commit", "-q", "-m", "initial")
        return project
    }

    private fun head(project: Path): String = RecallGit.run(project, "rev-parse", "HEAD").trim()

    /** The builds of one checkout: [publishes] makes the recording build leave a baseline for [project] in its kit. */
    private class Builds(
        private val root: Path,
        private val kit: Path?,
        private val publishes: Boolean,
        val events: MutableList<String> = mutableListOf(),
    ) : BuildRuns {
        override fun full(): FullRun = FullRun(true, emptyMap())
        override fun selecting(): SelectedRun = SelectedRun(emptyMap(), emptyMap(), emptyList())

        override fun inKit(root: Path, testKitDir: Path): BuildRuns = Builds(root, testKitDir, publishes, events)

        override fun recording(): SelectedRun {
            events += "recording:${root.fileName}"
            val directory = checkNotNull(kit).resolve("caches/testimpact/baseline/v1/repo")
            if (publishes) {
                Files.createDirectories(directory)
                Files.writeString(directory.resolve("task-${RecallGit.run(root, "rev-parse", "HEAD").trim()}.baseline"), "x")
            }
            return selecting()
        }

        override fun forWorktree(root: Path): BuildRuns = Builds(root, kit, publishes, events)

        override fun forget() {
            events += "forget:${root.fileName}"
        }

        override fun restoreSnapshots(snapshots: Map<String, ByteArray>) {
            events += "restore:${root.fileName}"
        }

        override fun lastNotes(): List<String> = listOf("core:test SKIPPED")
    }

    @Test
    fun `the baseline is published from the project and the mutants are built in a second work tree of the same commit`() {
        val project = project()
        val builds = Builds(project, null, publishes = true)
        ModeEnvironment(project, builds, "A.java").use { environment ->
            BaselineMode.prepare(environment).use { ready ->
                assertNull(ready.fault)
                assertEquals(worktree, ready.root)
                assertNotNull(ready.builds)
                assertEquals(head(project), head(worktree))
                assertEquals("recording:project", builds.events.first { it.startsWith("recording") })
                ready.enter()
                assertTrue("forget:project-baseline" in builds.events, builds.events.toString())
                assertFalse(ready.touches(Mutant(MutantKind.NEGATE_CONDITION, "A.java", 1)))
            }
            assertFalse(Files.exists(worktree), "the second work tree goes with the mode")
            assertFalse(Files.exists(kit), "the TestKit directory of the mode goes with it")
            assertFalse(RecallGit.run(project, "branch", "--list").contains("recall-baseline"))
        }
    }

    @Test
    fun `a task must compare with the baseline of the commit that was published`() {
        val project = project()
        ModeEnvironment(project, Builds(project, null, publishes = true), "A.java").use { environment ->
            BaselineMode.prepare(environment).use { ready ->
                val commit = head(project)
                assertNull(ready.expect(IncrementalLine(State.USED, delta = 1, baseline = commit)))
                assertNotNull(ready.expect(IncrementalLine(State.USED, delta = 1, baseline = "f".repeat(40))))
                assertNotNull(ready.expect(IncrementalLine(State.USED, delta = 1)))
            }
        }
    }

    @Test
    fun `a priming build that left no baseline is a fault that names what the build said and builds no work tree`() {
        val project = project()
        ModeEnvironment(project, Builds(project, null, publishes = false), "A.java").use { environment ->
            BaselineMode.prepare(environment).use { ready ->
                val fault = assertNotNull(ready.fault)
                assertTrue("left no baseline" in fault && "core:test SKIPPED" in fault, fault)
                assertNull(ready.root)
            }
            assertFalse(Files.exists(worktree))
        }
    }

    @Test
    fun `a run that cannot build in a kit of its own cannot measure the baseline`() {
        val project = project()
        val plain = object : BuildRuns {
            override fun full(): FullRun = FullRun(true, emptyMap())
            override fun selecting(): SelectedRun = SelectedRun(emptyMap(), emptyMap(), emptyList())
        }
        ModeEnvironment(project, plain, "A.java").use { environment ->
            BaselineMode.prepare(environment).use { ready -> assertNotNull(ready.fault) }
        }
        assertFalse(Files.exists(worktree))
    }

    @Test
    fun `the baseline mode accepts exactly one changed file and nothing else`() {
        assertNull(BaselineMode.expect(IncrementalLine(State.USED, delta = 1), false))
        assertNotNull(BaselineMode.expect(IncrementalLine(State.USED, delta = 2), false))
        assertNotNull(BaselineMode.expect(IncrementalLine(State.USED, delta = 0), false))
        assertNotNull(BaselineMode.expect(IncrementalLine(State.USED, delta = 3), false))
        assertNotNull(BaselineMode.expect(IncrementalLine(State.NONE), false))
        assertNotNull(BaselineMode.expect(IncrementalLine(State.IGNORED, reason = "base"), false))
        assertNotNull(BaselineMode.expect(null, false))
    }

    @Test
    fun `the sample is the first eight planned mutants`() {
        val planned = (1..20).map { Mutant(MutantKind.entries[it % MutantKind.entries.size], "a/src/main/kotlin/P$it.kt", it) }
        assertEquals(planned.take(8), BaselineMode.sample(planned))
    }
}
