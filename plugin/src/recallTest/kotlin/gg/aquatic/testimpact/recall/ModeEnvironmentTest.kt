package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class ModeEnvironmentTest {

    @TempDir
    lateinit var temp: Path

    private val sibling: Path get() = temp.resolve("project-worktree")

    private fun project(repository: Boolean): Path {
        val project = temp.resolve("project")
        Files.createDirectories(project)
        Files.writeString(project.resolve("A.java"), "class A {}\n")
        if (repository) {
            RecallGit.run(project, "init", "-q", "-b", "main")
            RecallGit.run(project, "add", "-A")
            RecallGit.run(project, "commit", "-q", "-m", "initial")
        }
        return project
    }

    private class Builds(private val other: BuildRuns?) : BuildRuns {
        override fun full(): FullRun = FullRun(true, emptyMap())
        override fun selecting(): SelectedRun = SelectedRun(emptyMap(), emptyMap(), emptyList())
        override fun forWorktree(root: Path): BuildRuns? = other
    }

    private class FailingPrime : BuildRuns {
        override fun full(): FullRun = FullRun(true, emptyMap())
        override fun prime(): FullRun = throw IllegalStateException("the second build failed")
        override fun selecting(): SelectedRun = SelectedRun(emptyMap(), emptyMap(), emptyList())
    }

    @Test
    fun `a work tree git cannot add leaves no snapshot and no directory`() {
        val project = project(repository = false)
        ModeEnvironment(project, Builds(FailingPrime()), "A.java").use { environment ->
            assertEquals(emptyMap(), environment.snapshotsInWorktree("A"))
        }
        assertFalse(Files.exists(sibling))
    }

    @Test
    fun `a work tree whose first build fails is removed again and leaves no snapshot`() {
        val project = project(repository = true)
        ModeEnvironment(project, Builds(FailingPrime()), "A.java").use { environment ->
            assertEquals(emptyMap(), environment.snapshotsInWorktree("A"))
            assertFalse(Files.exists(sibling), "the half-created work tree must be deleted")
            assertEquals(emptyMap(), environment.snapshotsInWorktree("W"))
        }
        val listed = RecallGit.run(project, "worktree", "list", "--porcelain")
        assertEquals(1, listed.lines().count { it.startsWith("worktree ") }, listed)
        assertTrue(Files.exists(project.resolve("A.java")))
    }

    private class Recording(private val head: MutableList<String>, private val root: Path) : BuildRuns {
        override fun full(): FullRun = FullRun(true, emptyMap())
        override fun selecting(): SelectedRun = SelectedRun(emptyMap(), emptyMap(), emptyList())
        override fun recording(): SelectedRun {
            head += RecallGit.run(root, "symbolic-ref", "-q", "--short", "HEAD").trim()
            return selecting()
        }
        override fun lastNotes(): List<String> = listOf("core:test SKIPPED")
    }

    @Test
    fun `the second work tree sits on a branch that is gone after close, and the prime says what it did`() {
        val project = project(repository = true)
        val heads = mutableListOf<String>()
        val other = Recording(heads, sibling)
        ModeEnvironment(project, Builds(other), "A.java").use { environment ->
            assertEquals(emptyMap(), environment.snapshotsInWorktree("W"))
            assertEquals(listOf("core:test SKIPPED"), environment.primeNotes("W", worktree = true))
            assertEquals(emptyList(), environment.primeNotes("W", worktree = false))
        }
        assertEquals(1, heads.size)
        assertFalse(RecallGit.run(project, "branch", "--list").contains(heads.single()), "the branch of the work tree must be deleted")
    }

    @Test
    fun `a project whose builds cannot make a second work tree creates nothing`() {
        val project = project(repository = true)
        ModeEnvironment(project, Builds(null), "A.java").use { environment ->
            assertEquals(emptyMap(), environment.snapshotsInWorktree("A"))
        }
        assertFalse(Files.exists(sibling))
    }
}
