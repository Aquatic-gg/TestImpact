package gg.aquatic.testimpact.durations

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class UserOrdererTest {
    private val property = UserOrderer.PROPERTY

    private fun directory(properties: String?): File {
        val dir = Files.createTempDirectory("classes").toFile()
        if (properties != null) dir.resolve("junit-platform.properties").writeText(properties)
        return dir
    }

    @Test
    fun `nothing set finds nothing`() {
        assertNull(UserOrderer.find(emptyMap(), listOf("-Xmx1g"), listOf(directory(null), directory("other=1"))))
    }

    @Test
    fun `a system property or a jvm argument counts`() {
        assertNotNull(UserOrderer.find(mapOf(property to "x.Orderer"), emptyList(), emptyList()))
        assertNotNull(UserOrderer.find(emptyMap(), listOf("-D$property=x.Orderer"), emptyList()))
    }

    @Test
    fun `a properties file in a directory or a jar counts`() {
        val jar = Files.createTempFile("conf", ".jar").toFile()
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("junit-platform.properties"))
            zip.write("$property=x.Orderer\n".toByteArray())
            zip.closeEntry()
        }

        assertContains(assertNotNull(UserOrderer.find(emptyMap(), emptyList(), listOf(directory("$property=x.Orderer")))), "sets")
        assertEquals(true, UserOrderer.find(emptyMap(), emptyList(), listOf(jar))?.contains(jar.name))
    }

    @Test
    fun `more entries than the search covers leave the order alone`() {
        val entries = List(1_001) { File("entry-$it") }

        assertContains(assertNotNull(UserOrderer.find(emptyMap(), emptyList(), entries)), "more than")
        assertNull(UserOrderer.find(emptyMap(), emptyList(), entries.take(1_000)))
    }

    @Test
    fun `a properties file that is too large leaves the order alone`() {
        val large = directory("# ".padEnd(70 * 1024, 'x') + "\n")
        val jar = Files.createTempFile("large", ".jar").toFile()
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("junit-platform.properties"))
            zip.write("# ".padEnd(70 * 1024, 'x').toByteArray())
            zip.closeEntry()
        }

        assertContains(assertNotNull(UserOrderer.find(emptyMap(), emptyList(), listOf(large))), "too large")
        assertContains(assertNotNull(UserOrderer.find(emptyMap(), emptyList(), listOf(jar))), "too large")
    }

    @Test
    fun `a setting found later is named even after an entry that is too large`() {
        val jar = Files.createTempFile("conf", ".jar").toFile()
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("junit-platform.properties"))
            zip.write("$property=x.Orderer\n".toByteArray())
            zip.closeEntry()
        }

        assertContains(assertNotNull(UserOrderer.find(emptyMap(), emptyList(), listOf(directory("a=b".padEnd(70 * 1024, 'x')), jar))), "sets")
    }

    @Test
    fun `an unreadable jar or file does not fail the search`() {
        val broken = Files.createTempFile("broken", ".jar").toFile().apply { writeText("not a zip") }

        assertNull(UserOrderer.find(emptyMap(), emptyList(), listOf(broken, File("missing-entry"))))
    }
}
