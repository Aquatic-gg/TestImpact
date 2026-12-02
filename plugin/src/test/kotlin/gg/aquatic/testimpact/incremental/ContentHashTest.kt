package gg.aquatic.testimpact.incremental

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ContentHashTest {
    @TempDir
    lateinit var temp: Path

    private fun root(): Path = Files.createDirectories(temp.resolve("repo"))

    private fun write(relative: String, bytes: ByteArray): Path {
        val file = root().resolve(relative)
        Files.createDirectories(file.parent)
        return Files.write(file, bytes)
    }

    private fun symlink(link: Path, target: Path) {
        try {
            Files.createSymbolicLink(link, target)
        } catch (e: IOException) {
            assumeTrue(false, "symbolic links are not available: ${e.message}")
        } catch (e: UnsupportedOperationException) {
            assumeTrue(false, "symbolic links are not available: ${e.message}")
        }
    }

    @Test
    fun `equal bytes give an equal hash and different bytes another`() {
        write("a.kt", "class A".toByteArray())
        write("b.kt", "class A".toByteArray())
        write("c.kt", "class C".toByteArray())
        val hash = ContentHash(root())

        assertEquals(hash.of("a.kt"), hash.of("b.kt"))
        assertNotEquals(hash.of("a.kt"), hash.of("c.kt"))
        assertEquals(ContentHash.sha256("class A".toByteArray()), hash.of("a.kt"))
    }

    @Test
    fun `a line ending change is a content change`() {
        write("lf.kt", "a\nb\n".toByteArray())
        write("crlf.kt", "a\r\nb\r\n".toByteArray())
        val hash = ContentHash(root())

        assertNotEquals(hash.of("lf.kt"), hash.of("crlf.kt"))
    }

    @Test
    fun `a missing file is absent`() {
        assertEquals(ContentHash.ABSENT, ContentHash(root()).of("gone/Gone.kt"))
    }

    @Test
    fun `a directory is opaque`() {
        Files.createDirectories(root().resolve("module"))

        assertEquals(ContentHash.OPAQUE, ContentHash(root()).of("module"))
    }

    @Test
    fun `a file over the limit is opaque and one at the limit is hashed`() {
        write("big.bin", ByteArray(11))
        write("fits.bin", ByteArray(10))
        val hash = ContentHash(root(), maxBytes = 10)

        assertEquals(ContentHash.OPAQUE, hash.of("big.bin"))
        assertEquals(ContentHash.sha256(ByteArray(10)), hash.of("fits.bin"))
    }

    @Test
    fun `a symlink out of the tree is opaque`() {
        val outside = Files.write(temp.resolve("outside.txt"), "secret".toByteArray())
        symlink(root().resolve("leak"), outside)

        assertEquals(ContentHash.OPAQUE, ContentHash(root()).of("leak"))
    }

    @Test
    fun `a file behind a linked directory out of the tree is opaque`() {
        val outside = Files.createDirectories(temp.resolve("elsewhere"))
        Files.write(outside.resolve("x.kt"), "x".toByteArray())
        symlink(root().resolve("linked"), outside)

        assertEquals(ContentHash.OPAQUE, ContentHash(root()).of("linked/x.kt"))
    }

    @Test
    fun `a symlink inside the tree hashes its target text`() {
        write("real.kt", "class R".toByteArray())
        symlink(root().resolve("alias.kt"), Path.of("real.kt"))
        val hash = ContentHash(root())

        assertEquals(ContentHash.sha256("symlink:real.kt"), hash.of("alias.kt"))
        assertNotEquals(hash.of("real.kt"), hash.of("alias.kt"))
    }

    @Test
    fun `a path that cannot exist is not an error`() {
        assertEquals(ContentHash.ABSENT, ContentHash(root()).of("../outside/../x"))
        assertEquals(ContentHash.OPAQUE, ContentHash(temp.resolve("no-such-root")).of("a.kt"))
    }
}
