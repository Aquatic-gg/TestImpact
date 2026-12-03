package gg.aquatic.testimpact.results

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import kotlin.io.path.createDirectories
import kotlin.io.path.outputStream
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ResourceDigestTest {
    @TempDir
    lateinit var tmp: Path

    private fun directory(name: String, files: Map<String, String>): Path {
        val root = tmp.resolve(name).createDirectories()
        for ((path, text) in files) {
            val file = root.resolve(path)
            file.parent.createDirectories()
            file.writeText(text)
        }
        return root
    }

    private fun jar(name: String, files: Map<String, String>): Path {
        val file = tmp.resolve(name)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((path, text) in files) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `class files are ignored and a resource edit or a new resource moves the digest`() {
        val before = directory("a", mapOf("p/A.class" to "x", "conf/app.yml" to "one"))
        val sameResources = directory("b", mapOf("p/A.class" to "changed", "conf/app.yml" to "one"))
        val edited = directory("c", mapOf("p/A.class" to "x", "conf/app.yml" to "two"))
        val added = directory("d", mapOf("p/A.class" to "x", "conf/app.yml" to "one", "extra.txt" to "e"))

        val digest = assertNotNull(ResourceDigest.of(listOf(before)))
        assertEquals(digest, ResourceDigest.of(listOf(sameResources)))
        assertNotEquals(digest, ResourceDigest.of(listOf(edited)))
        assertNotEquals(digest, ResourceDigest.of(listOf(added)))
    }

    @Test
    fun `the location of a root does not matter and a jar counts like a directory of its entries`() {
        val dir = directory("dir", mapOf("conf/app.yml" to "one"))
        val moved = directory("elsewhere/dir2", mapOf("conf/app.yml" to "one"))
        val jar = jar("lib.jar", mapOf("conf/app.yml" to "one", "p/A.class" to "x"))

        assertEquals(ResourceDigest.of(listOf(dir)), ResourceDigest.of(listOf(moved)))
        assertEquals(ResourceDigest.of(listOf(dir)), ResourceDigest.of(listOf(jar)))
    }

    @Test
    fun `a missing root counts as empty and a corrupt jar gives no digest`() {
        assertNotNull(ResourceDigest.of(listOf(tmp.resolve("missing"))))
        val broken = tmp.resolve("broken.jar").also { it.writeText("not a zip") }

        assertNull(ResourceDigest.of(listOf(broken)))
    }

    @Test
    fun `a link inside a root gives no digest`() {
        val root = directory("linked", mapOf("a.txt" to "a"))
        val target = directory("target", mapOf("b.txt" to "b"))
        val created = runCatching { Files.createSymbolicLink(root.resolve("link"), target) }
        assumeTrue(created.isSuccess, "symbolic links are not available")

        assertNull(ResourceDigest.of(listOf(root)))
    }
}
