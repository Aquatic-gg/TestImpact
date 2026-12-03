package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.change.internal.GitRunner
import java.nio.file.Path
import org.junit.jupiter.api.io.TempDir
import kotlin.io.path.createDirectories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RepositoryIdTest {
    @TempDir
    lateinit var tmp: Path

    private val git = GitRunner()

    private fun run(dir: Path, vararg args: String): String {
        val result = git.run(dir, args.toList())
        assertEquals(0, result.exitCode, "git ${args.toList()}: ${result.detail}")
        return String(result.stdout).trim()
    }

    private fun repository(name: String): Path {
        val dir = tmp.resolve(name).createDirectories()
        run(dir, "init", "-q", "-b", "main")
        commit(dir, "first in $name")
        return dir
    }

    private fun commit(dir: Path, message: String) =
        run(dir, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-q", "--allow-empty", "-m", message)

    @Test
    fun `the id is 64 hex characters and does not change with new commits`() {
        val dir = repository("a")
        val before = assertNotNull(RepositoryId.of(dir))
        commit(dir, "second")

        assertTrue(Regex("[0-9a-f]{64}").matches(before))
        assertEquals(before, RepositoryId.of(dir))
    }

    @Test
    fun `a clone and a worktree share the id and an unrelated repository does not`() {
        val origin = repository("origin")
        run(tmp, "clone", "-q", origin.toString(), "clone")
        run(origin, "worktree", "add", "-q", "-b", "side", tmp.resolve("tree").toString())

        val id = RepositoryId.of(origin)
        assertEquals(id, RepositoryId.of(tmp.resolve("clone")))
        assertEquals(id, RepositoryId.of(tmp.resolve("tree")))
        assertNotEquals(id, RepositoryId.of(repository("other")))
    }

    @Test
    fun `a directory without a repository, an unborn branch and a shallow clone have no id`() {
        assertNull(RepositoryId.of(tmp.resolve("plain").createDirectories()))
        val empty = tmp.resolve("empty").createDirectories()
        run(empty, "init", "-q", "-b", "main")
        assertNull(RepositoryId.of(empty))

        val origin = repository("origin")
        commit(origin, "second")
        run(tmp, "clone", "-q", "--no-local", "--depth", "1", origin.toString(), "shallow")
        assertNull(RepositoryId.of(tmp.resolve("shallow")))
    }

    @Test
    fun `a missing git executable gives no id`() {
        val dir = repository("a")

        assertNull(RepositoryId.of(dir, GitRunner(executable = "testimpact-no-such-git")))
    }
}
