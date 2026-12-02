package gg.aquatic.testimpact.results

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import org.junit.jupiter.api.io.TempDir
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class LibraryDigestTest {
    @TempDir
    lateinit var tmp: Path

    private val sha1 = "0123456789abcdef0123456789abcdef01234567"

    @Test
    fun `a jar in the module cache is named by the sha1 directory without reading it`() {
        val jar = tmp.resolve("modules-2/files-2.1/org.acme/lib/1.0/$sha1/lib-1.0.jar")
        jar.parent.createDirectories()
        jar.writeText("content")

        assertEquals("sha1:$sha1", LibraryDigest().of(jar))
        jar.writeText("other content, same path")
        assertEquals("sha1:$sha1", LibraryDigest().of(jar))
    }

    @Test
    fun `a sha1 looking directory outside the module cache is hashed by content`() {
        val jar = tmp.resolve("somewhere/org.acme/lib/1.0/$sha1/lib-1.0.jar")
        jar.parent.createDirectories()
        jar.writeText("content")

        val digest = LibraryDigest().of(jar)

        assertEquals(true, digest?.startsWith("sha256:"))
    }

    @Test
    fun `other files are hashed by content and the same bytes at another path give the same digest`() {
        val first = tmp.resolve("a.jar").also { it.writeText("same") }
        val second = tmp.resolve("b.jar").also { it.writeText("same") }
        val third = tmp.resolve("c.jar").also { it.writeText("different") }
        val digests = LibraryDigest()

        assertEquals(digests.of(first), digests.of(second))
        assertNotEquals(digests.of(first), digests.of(third))
    }

    @Test
    fun `a result is remembered per path, size and time and recomputed when the file changes`() {
        val jar = tmp.resolve("a.jar").also { it.writeText("one") }
        val digests = LibraryDigest()
        val before = digests.of(jar)

        jar.writeText("two")
        Files.setLastModifiedTime(jar, FileTime.fromMillis(Files.getLastModifiedTime(jar).toMillis() + 5_000))

        assertNotEquals(before, digests.of(jar))
    }

    @Test
    fun `a directory and a missing file have no digest`() {
        val directory = tmp.resolve("classes").also { it.createDirectories() }
        assertNull(LibraryDigest().of(directory))
        assertNull(LibraryDigest().of(tmp.resolve("missing.jar")))
    }

    @Test
    fun `the memory is bounded`() {
        val digests = LibraryDigest(maxEntries = 2)
        val files = (0 until 5).map { n -> tmp.resolve("$n.jar").also { it.writeText("c$n") } }

        val first = files.map { digests.of(it) }
        val second = files.map { digests.of(it) }

        assertEquals(first, second)
    }
}
