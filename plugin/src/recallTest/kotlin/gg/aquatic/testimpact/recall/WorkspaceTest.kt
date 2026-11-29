package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class WorkspaceTest {

    @TempDir
    lateinit var temp: Path

    @Test
    fun `an external project is cloned from HEAD and the source stays untouched`() {
        val source = temp.resolve("source")
        Files.createDirectories(source.resolve("src/main/java"))
        Files.writeString(source.resolve("src/main/java/A.java"), "class A {}\n")
        RecallGit.run(source, "init", "-q", "-b", "main")
        RecallGit.run(source, "add", "-A")
        RecallGit.run(source, "commit", "-q", "-m", "initial")
        Files.writeString(source.resolve("src/main/java/A.java"), "class A { int uncommitted; }\n")
        val before = snapshot(source)

        val workspace = Workspace.external(source, temp.resolve("work"), seed = 5)
        Files.writeString(workspace.root.resolve("src/main/java/A.java"), "class A { int mutated; }\n")
        workspace.close()

        assertEquals(before, snapshot(source), "the source work tree and its .git are byte for byte unchanged")
        assertFalse(Files.exists(workspace.root))
    }

    @Test
    fun `the clone holds the committed state only and has no remote`() {
        val source = temp.resolve("source")
        Files.createDirectories(source)
        Files.writeString(source.resolve("A.txt"), "committed\n")
        RecallGit.run(source, "init", "-q", "-b", "main")
        RecallGit.run(source, "add", "-A")
        RecallGit.run(source, "commit", "-q", "-m", "initial")
        Files.writeString(source.resolve("A.txt"), "edited\n")
        Files.writeString(source.resolve("B.txt"), "untracked\n")

        Workspace.external(source, temp.resolve("work"), seed = 1).use { workspace ->
            assertEquals("committed\n", Files.readString(workspace.root.resolve("A.txt")))
            assertFalse(Files.exists(workspace.root.resolve("B.txt")))
            assertEquals("", RecallGit.run(workspace.root, "remote").trim())
            assertEquals(RecallGit.run(source, "rev-parse", "HEAD").trim(), workspace.treeSha)
        }
    }

    @Test
    fun `a directory that is not a git work tree is rejected`() {
        val plain = Files.createDirectories(temp.resolve("plain"))
        assertFailsWith<IllegalArgumentException> { Workspace.external(plain, temp.resolve("work"), seed = 1) }
        assertFalse(Files.exists(temp.resolve("work")), "nothing is created for a rejected project")
    }

    @Test
    fun `the corpus is copied with its tokens replaced and committed`() {
        val corpus = temp.resolve("corpus")
        Files.createDirectories(corpus.resolve("app/src/main"))
        Files.writeString(corpus.resolve("build.gradle.kts"), "kotlin(\"jvm\") version \"@KOTLIN_VERSION@\"\n")
        Files.writeString(corpus.resolve("app/src/main/Note.txt"), "keep @KOTLIN_VERSION@\n")

        Workspace.corpus(corpus, temp.resolve("work"), seed = 3, mapOf("KOTLIN_VERSION" to "9.9.9")).use { workspace ->
            assertEquals("kotlin(\"jvm\") version \"9.9.9\"\n", Files.readString(workspace.root.resolve("build.gradle.kts")))
            assertEquals("keep @KOTLIN_VERSION@\n", Files.readString(workspace.root.resolve("app/src/main/Note.txt")))
            assertEquals("", RecallGit.run(workspace.root, "status", "--porcelain").trim())
            assertTrue(workspace.treeSha.length >= 40)
        }
        assertEquals("keep @KOTLIN_VERSION@\n", Files.readString(corpus.resolve("app/src/main/Note.txt")))
    }

    @Test
    fun `a missing corpus is rejected`() {
        assertFailsWith<IllegalArgumentException> { Workspace.corpus(temp.resolve("none"), temp.resolve("work"), 1, emptyMap()) }
    }

    private fun snapshot(root: Path): Map<String, String> = Files.walk(root).use { stream ->
        stream.filter { Files.isRegularFile(it) }.toList().associate { file ->
            root.relativize(file).toString().replace('\\', '/') to
                "${Files.size(file)}:${Files.getLastModifiedTime(file).toMillis()}:${Files.readAllBytes(file).contentHashCode()}"
        }
    }
}
