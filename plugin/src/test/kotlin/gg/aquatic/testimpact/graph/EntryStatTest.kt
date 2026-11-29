package gg.aquatic.testimpact.graph

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.io.TempDir

internal class EntryStatTest {
    @TempDir
    lateinit var dir: Path

    private fun stat(file: Path): EntryStat? =
        EntryStat.ofFile("A.class", file, Files.readAttributes(file, BasicFileAttributes::class.java))

    @Test
    fun `a file stat carries size and mtime`() {
        val file = dir.resolve("A.class")
        Files.write(file, ByteArray(7))
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_700_000_000_123L))
        val stat = assertNotNull(stat(file))
        assertEquals("A.class", stat.name)
        assertEquals(7L, stat.size)
        assertEquals(1_700_000_000_123_000_000L, stat.mtimeNs)
        assertEquals(EntryStat.NONE, stat.containerSize)
        assertEquals(EntryStat.NONE, stat.crc)
    }

    @Test
    fun `a changed size or mtime changes the stat`() {
        val file = dir.resolve("A.class")
        Files.write(file, ByteArray(7))
        val before = assertNotNull(stat(file))
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_600_000_000_000L))
        assertNotEquals(before, stat(file))
        Files.write(file, ByteArray(8))
        assertNotEquals(before.size, assertNotNull(stat(file)).size)
    }

    @Test
    fun `a missing jar has no stat`() {
        assertNull(EntryStat.ofJar(dir.resolve("gone.jar")))
    }

    @Test
    fun `a jar entry takes the jar stat with its own size and checksum`() {
        val jar = dir.resolve("a.jar")
        ZipOutputStream(Files.newOutputStream(jar)).use {
            it.putNextEntry(ZipEntry("p/A.class"))
            it.write(ByteArray(12) { b -> b.toByte() })
            it.closeEntry()
        }
        val jarStat = assertNotNull(EntryStat.ofJar(jar))
        ZipFile(jar.toFile()).use { zip ->
            val entry = zip.getEntry("p/A.class")
            val stat = assertNotNull(jarStat.forJarEntry(entry))
            assertEquals("p/A.class", stat.name)
            assertEquals(12L, stat.size)
            assertEquals(Files.size(jar), stat.containerSize)
            assertEquals(entry.crc, stat.crc)
            assertEquals(jarStat.mtimeNs, stat.mtimeNs)
            assertEquals(jarStat.ino, stat.ino)
        }
    }

    @Test
    fun `an entry without a stated size or checksum has no stat`() {
        val jarStat = EntryStat("a.jar", 100, 1, 2, 3, 4, 5, EntryStat.NONE, EntryStat.NONE)
        assertNull(jarStat.forJarEntry(ZipEntry("A.class")))
    }
}
