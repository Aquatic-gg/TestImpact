package gg.aquatic.testimpact.gradle.internal

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitCommonDirTest {
    @TempDir
    lateinit var temp: Path

    private fun real(path: Path): Path = path.toRealPath()

    @Test
    fun `a git directory is its own common directory`() {
        val repo = Files.createDirectories(temp.resolve("repo"))
        val git = Files.createDirectories(repo.resolve(".git"))
        val nested = Files.createDirectories(repo.resolve("a/b"))
        assertEquals(real(git), GitCommonDir.find(repo))
        assertEquals(real(git), GitCommonDir.find(nested))
    }

    @Test
    fun `a linked worktree resolves to the common directory through a relative gitdir`() {
        val git = Files.createDirectories(temp.resolve("main/.git"))
        val admin = Files.createDirectories(git.resolve("worktrees/b"))
        Files.writeString(admin.resolve("commondir"), "../..\n")
        val worktree = Files.createDirectories(temp.resolve("b"))
        Files.writeString(worktree.resolve(".git"), "gitdir: ../main/.git/worktrees/b\n")
        assertEquals(real(git), GitCommonDir.find(worktree))
    }

    @Test
    fun `an absolute gitdir works and both worktrees share one id`() {
        val git = Files.createDirectories(temp.resolve("main/.git"))
        val admin = Files.createDirectories(git.resolve("worktrees/b"))
        Files.writeString(admin.resolve("commondir"), "../..")
        val worktree = Files.createDirectories(temp.resolve("b"))
        Files.writeString(worktree.resolve(".git"), "gitdir: ${admin.toAbsolutePath()}\n")
        val found = GitCommonDir.find(worktree)!!
        assertEquals(real(git), found)
        assertEquals(GitCommonDir.repoId(real(git)), GitCommonDir.repoId(found))
    }

    @Test
    fun `a submodule style gitdir without commondir is its own common directory`() {
        val modules = Files.createDirectories(temp.resolve("super/.git/modules/m"))
        val sub = Files.createDirectories(temp.resolve("super/m"))
        Files.writeString(sub.resolve(".git"), "gitdir: ../.git/modules/m\n")
        assertEquals(real(modules), GitCommonDir.find(sub))
    }

    @Test
    fun `different repositories have different ids and an id is a hash`() {
        val a = Files.createDirectories(temp.resolve("a/.git"))
        val b = Files.createDirectories(temp.resolve("b/.git"))
        assertNotEquals(GitCommonDir.repoId(a), GitCommonDir.repoId(b))
        assertTrue(Regex("[0-9a-f]{64}").matches(GitCommonDir.repoId(a)))
    }

    @Test
    fun `no repository, a garbage file or a missing target is null`() {
        val none = Files.createDirectories(temp.resolve("none"))
        val garbage = Files.createDirectories(temp.resolve("garbage"))
        Files.writeString(garbage.resolve(".git"), "not a pointer")
        val dangling = Files.createDirectories(temp.resolve("dangling"))
        Files.writeString(dangling.resolve(".git"), "gitdir: ../nowhere")
        val huge = Files.createDirectories(temp.resolve("huge"))
        Files.writeString(huge.resolve(".git"), "gitdir: " + "x".repeat(10_000))
        assertNull(GitCommonDir.find(garbage))
        assertNull(GitCommonDir.find(dangling))
        assertNull(GitCommonDir.find(huge))
        assertNull(GitCommonDir.find(temp.resolve("missing/dir")))
        assertNull(GitCommonDir.find(none))
    }
}
