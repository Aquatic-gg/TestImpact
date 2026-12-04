package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.TempGitRepo
import gg.aquatic.testimpact.change.internal.GitRunner
import gg.aquatic.testimpact.gradle.internal.GitCommonDir
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BaselineRunnerTest {

    private class Fixture(val repo: TempGitRepo) {
        val home: Path = repo.base.resolve("guh")
        val scratch: Path = repo.sibling("repo.testimpact-baseline")
        val calls = ArrayList<Path>()
        val arguments = ArrayList<List<String>>()
        val repoId: String = GitCommonDir.repoId(assertNotNull(GitCommonDir.find(repo.dir)))
        val commit: String = repo.git("rev-parse", "HEAD")
        val store: Path = home.resolve("caches").resolve("testimpact").resolve("baseline").resolve("v1").resolve(repoId)

        fun file(): Path = store.resolve("0123456789abcdef-$commit.baseline")

        fun runner(exit: Int = 0, writes: Boolean = true) = BaselineRunner(
            git = GitRunner(envOverrides = repo.env),
            launch = { dir, args ->
                calls.add(dir)
                arguments.add(args)
                assertTrue(Files.exists(dir.resolve("a.txt")), "the scratch worktree is checked out")
                if (writes) {
                    Files.createDirectories(store)
                    Files.writeString(file(), "x")
                }
                exit
            },
            checkoutGit = GitRunner(envOverrides = repo.env),
        )

        fun run(runner: BaselineRunner, settings: Path = repo.dir, baseRef: String? = null) =
            runner.run(settings, home, baseRef, listOf("test"))

        fun worktrees(): Int = repo.git("worktree", "list", "--porcelain").lines().count { it.startsWith("worktree ") }
    }

    private fun withFixture(block: (Fixture) -> Unit) = TempGitRepo.create().use { repo ->
        repo.write("a.txt", "one\n")
        repo.commitAll("one")
        block(Fixture(repo))
    }

    private fun untouched(fixture: Fixture, block: () -> Unit) {
        val repo = fixture.repo
        repo.write("dirty.txt", "mine\n")
        val head = repo.git("rev-parse", "HEAD")
        val status = repo.git("status", "--porcelain")
        val branches = repo.git("branch", "--list")
        block()
        assertEquals(head, repo.git("rev-parse", "HEAD"))
        assertEquals(status, repo.git("status", "--porcelain"))
        assertEquals(branches, repo.git("branch", "--list"))
        assertEquals("mine\n", Files.readString(repo.dir.resolve("dirty.txt")))
    }

    @Test
    fun `a green build that wrote a baseline is published and the scratch worktree is gone`() = withFixture { fixture ->
        untouched(fixture) {
            val result = fixture.run(fixture.runner())

            val published = assertIs<BaselineRunResult.Published>(result)
            assertEquals(fixture.commit, published.commit)
            assertEquals("main", published.ref)
            assertEquals(1, published.written)
            assertEquals(0, published.unchanged)
            assertEquals(listOf(fixture.file()), published.files)
            assertFalse(Files.exists(fixture.scratch))
            assertEquals(1, fixture.worktrees())
            assertTrue("--rerun" in fixture.arguments.single())
        }
    }

    @Test
    fun `the build runs in the scratch worktree and not in the invoking checkout`() = withFixture { fixture ->
        fixture.run(fixture.runner())

        assertEquals(1, fixture.calls.size)
        assertEquals(fixture.scratch.fileName, fixture.calls.single().fileName)
        assertFalse(fixture.calls.single().startsWith(fixture.repo.dir))
    }

    @Test
    fun `a baseline that was there before and not rewritten is counted as unchanged`() = withFixture { fixture ->
        Files.createDirectories(fixture.store)
        Files.writeString(fixture.file(), "x")
        Files.setLastModifiedTime(fixture.file(), FileTime.fromMillis(1_000_000L))

        val published = assertIs<BaselineRunResult.Published>(fixture.run(fixture.runner(writes = false)))

        assertEquals(0, published.written)
        assertEquals(1, published.unchanged)
    }

    @Test
    fun `a red build says which baselines of green tasks it kept`() = withFixture { fixture ->
        val kept = assertIs<BaselineRunResult.Failed>(fixture.run(fixture.runner(exit = 1, writes = true))).reason
        assertTrue("exit 1" in kept && "1 baseline(s)" in kept && "kept" in kept, kept)
        assertFalse("no baseline written" in kept, kept)
        assertTrue(Files.exists(fixture.file()))

        val none = assertIs<BaselineRunResult.Failed>(fixture.run(fixture.runner(exit = 1, writes = false))).reason
        assertTrue("no baseline written" in none, none)
    }

    @Test
    fun `the runner lock file stays after a run so two runs can never lock different files`() = withFixture { fixture ->
        val lockFile = fixture.home.resolve("caches").resolve("testimpact").resolve("baseline").resolve("runner-${fixture.repoId}.lock")

        fixture.run(fixture.runner())
        assertTrue(Files.exists(lockFile))

        assertIs<BaselineRunResult.Published>(fixture.run(fixture.runner()))
        assertTrue(Files.exists(lockFile))
    }

    @Test
    fun `another worktree whose directory is missing keeps its record`() = withFixture { fixture ->
        val foreign = fixture.repo.sibling("foreign-worktree")
        fixture.repo.git("worktree", "add", "--detach", foreign.toString(), "HEAD")
        foreign.toFile().deleteRecursively()
        assertEquals(2, fixture.worktrees())

        assertIs<BaselineRunResult.Published>(fixture.run(fixture.runner()))

        assertEquals(2, fixture.worktrees())
        assertTrue(fixture.repo.git("worktree", "list", "--porcelain").contains("foreign-worktree"))
    }

    @Test
    fun `a scratch worktree registered but missing is replaced without pruning`() = withFixture { fixture ->
        fixture.repo.git("worktree", "add", "--detach", fixture.scratch.toString(), "HEAD")
        fixture.scratch.toFile().deleteRecursively()

        assertIs<BaselineRunResult.Published>(fixture.run(fixture.runner()))

        assertFalse(Files.exists(fixture.scratch))
        assertEquals(1, fixture.worktrees())
    }

    @Test
    fun `a scratch worktree git cannot remove is deleted by hand and no other record is pruned`() = withFixture { fixture ->
        val foreign = fixture.repo.sibling("foreign-worktree")
        fixture.repo.git("worktree", "add", "--detach", foreign.toString(), "HEAD")
        foreign.toFile().deleteRecursively()
        val locking = BaselineRunner(
            git = GitRunner(envOverrides = fixture.repo.env),
            launch = { dir, _ ->
                fixture.repo.git("worktree", "lock", dir.toString())
                Files.createDirectories(fixture.store)
                Files.writeString(fixture.file(), "x")
                0
            },
            checkoutGit = GitRunner(envOverrides = fixture.repo.env),
            removeAttempts = 2,
            removeDelay = java.time.Duration.ofMillis(10),
        )

        assertIs<BaselineRunResult.Published>(fixture.run(locking))

        assertFalse(Files.exists(fixture.scratch))
        assertTrue(fixture.repo.git("worktree", "list", "--porcelain").contains("foreign-worktree"))
    }

    @Test
    fun `a failing build leaves no scratch worktree and reports its exit code`() = withFixture { fixture ->
        untouched(fixture) {
            val result = fixture.run(fixture.runner(exit = 1, writes = false))

            assertTrue("exit 1" in assertIs<BaselineRunResult.Failed>(result).reason)
            assertFalse(Files.exists(fixture.scratch))
            assertEquals(1, fixture.worktrees())
        }
    }

    @Test
    fun `a green build that left no baseline is a failure`() = withFixture { fixture ->
        val result = fixture.run(fixture.runner(writes = false))

        assertTrue("left no baseline" in assertIs<BaselineRunResult.Failed>(result).reason)
        assertFalse(Files.exists(fixture.scratch))
    }

    @Test
    fun `a leftover scratch worktree of an earlier run is reclaimed`() = withFixture { fixture ->
        fixture.repo.git("worktree", "add", "--detach", fixture.scratch.toString(), "HEAD")
        Files.writeString(fixture.scratch.resolve("junk.txt"), "x")

        val result = fixture.run(fixture.runner())

        assertIs<BaselineRunResult.Published>(result)
        assertFalse(Files.exists(fixture.scratch))
        assertEquals(1, fixture.worktrees())
    }

    @Test
    fun `a directory at the scratch path that is not a worktree is refused and untouched`() = withFixture { fixture ->
        Files.createDirectories(fixture.scratch)
        Files.writeString(fixture.scratch.resolve("mine.txt"), "keep")

        val result = fixture.run(fixture.runner())

        assertTrue("not a worktree" in assertIs<BaselineRunResult.Failed>(result).reason)
        assertEquals("keep", Files.readString(fixture.scratch.resolve("mine.txt")))
        assertTrue(fixture.calls.isEmpty())
    }

    @Test
    fun `a lock held by another run stops this one before any worktree is touched`() = withFixture { fixture ->
        val lockFile = fixture.home.resolve("caches").resolve("testimpact").resolve("baseline").resolve("runner-${fixture.repoId}.lock")
        Files.createDirectories(lockFile.parent)
        FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            assertNotNull(channel.tryLock())

            val result = fixture.run(fixture.runner())

            assertTrue("another baseline run" in assertIs<BaselineRunResult.Failed>(result).reason)
        }
        assertTrue(fixture.calls.isEmpty())
        assertFalse(Files.exists(fixture.scratch))
        assertEquals(1, fixture.worktrees())
    }

    @Test
    fun `a settings directory outside any repository points at the in-place baseline`() {
        TempGitRepo.create(init = false).use { repo ->
            val fixtureHome = repo.base.resolve("guh")
            val runner = BaselineRunner(
                git = GitRunner(envOverrides = repo.env),
                launch = { _, _ -> error("must not launch") },
                checkoutGit = GitRunner(envOverrides = repo.env),
            )

            val result = runner.run(repo.dir, fixtureHome, null, listOf("test"))

            assertTrue("outside any repository" in assertIs<BaselineRunResult.Failed>(result).reason)
        }
    }

    @Test
    fun `an unknown requested base ref is a failure that names it`() = withFixture { fixture ->
        val result = fixture.run(fixture.runner(), baseRef = "no-such-ref")

        assertTrue("no-such-ref" in assertIs<BaselineRunResult.Failed>(result).reason)
        assertTrue(fixture.calls.isEmpty())
    }

    @Test
    fun `a task name that could be an option is refused before anything is created`() = withFixture { fixture ->
        val result = fixture.runner().run(fixture.repo.dir, fixture.home, null, listOf("--init-script"))

        assertIs<BaselineRunResult.Failed>(result)
        assertFalse(Files.exists(fixture.scratch))
    }
}
