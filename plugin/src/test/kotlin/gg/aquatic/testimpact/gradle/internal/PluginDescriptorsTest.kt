package gg.aquatic.testimpact.gradle.internal

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class PluginDescriptorsTest {
    @TempDir
    lateinit var temp: Path

    private fun jar(name: String, vararg entries: Pair<String, ByteArray>): Path {
        val file = temp.resolve(name)
        ZipOutputStream(Files.newOutputStream(file)).use { zip ->
            for ((entry, bytes) in entries) {
                zip.putNextEntry(ZipEntry(entry))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun descriptor(cls: String) = "implementation-class=$cls\n".toByteArray()

    @Test
    fun `a jar maps the class to its id`() {
        val jar = jar("a.jar", "META-INF/gradle-plugins/conv.x.properties" to descriptor("p.ConvX"))
        assertEquals(mapOf("p.ConvX" to setOf("conv.x")), PluginDescriptors.read(listOf(jar), emptyList()))
    }

    @Test
    fun `a directory maps the class to its id`() {
        val dir = temp.resolve("classes").resolve("META-INF").resolve("gradle-plugins").createDirectories()
        dir.resolve("conv.y.properties").writeText("implementation-class = p.ConvY")
        assertEquals(mapOf("p.ConvY" to setOf("conv.y")), PluginDescriptors.read(listOf(temp.resolve("classes")), emptyList()))
    }

    @Test
    fun `the build directory of a logic build is read`() {
        val dir = temp.resolve("logic").resolve("build").resolve("pluginDescriptors").createDirectories()
        dir.resolve("conv.z.properties").writeText("implementation-class=p.ConvZ")
        assertEquals(mapOf("p.ConvZ" to setOf("conv.z")), PluginDescriptors.read(emptyList(), listOf(temp.resolve("logic"))))
    }

    @Test
    fun `a crowded location cannot use up the cap before the logic build`() {
        val crowded = jar(
            "crowded.jar",
            *(1..PluginDescriptors.MAX_DESCRIPTORS + 10).map { "META-INF/gradle-plugins/id$it.properties" to descriptor("p.C$it") }.toTypedArray(),
        )
        val dir = temp.resolve("logic").resolve("build").resolve("pluginDescriptors").createDirectories()
        dir.resolve("conv.z.properties").writeText("implementation-class=p.ConvZ")

        val found = PluginDescriptors.read(listOf(crowded), listOf(temp.resolve("logic")))

        assertEquals(setOf("conv.z"), found.getValue("p.ConvZ"))
        assertEquals(PluginDescriptors.MAX_DESCRIPTORS, found.values.sumOf { it.size })
    }

    @Test
    fun `several ids may name one class`() {
        val jar = jar(
            "a.jar",
            "META-INF/gradle-plugins/one.properties" to descriptor("p.C"),
            "META-INF/gradle-plugins/two.properties" to descriptor("p.C"),
        )
        assertEquals(setOf("one", "two"), PluginDescriptors.read(listOf(jar), emptyList()).getValue("p.C"))
    }

    @Test
    fun `an oversized or malformed descriptor contributes nothing`() {
        val big = ByteArrayOutputStream().apply {
            write(descriptor("p.Big"))
            write(ByteArray(PluginDescriptors.MAX_FILE_BYTES))
        }.toByteArray()
        val jar = jar(
            "a.jar",
            "META-INF/gradle-plugins/big.properties" to big,
            "META-INF/gradle-plugins/bad.properties" to "implementation-class=\\uZZ".toByteArray(),
            "META-INF/gradle-plugins/none.properties" to "other=1".toByteArray(),
            "META-INF/gradle-plugins/ok.properties" to descriptor("p.Ok"),
        )
        assertEquals(mapOf("p.Ok" to setOf("ok")), PluginDescriptors.read(listOf(jar), emptyList()))
    }

    @Test
    fun `an unreadable or missing location contributes nothing`() {
        val broken = temp.resolve("broken.jar").also { it.writeText("not a zip") }
        val good = jar("good.jar", "META-INF/gradle-plugins/ok.properties" to descriptor("p.Ok"))
        assertEquals(
            mapOf("p.Ok" to setOf("ok")),
            PluginDescriptors.read(listOf(broken, temp.resolve("missing.jar"), good), emptyList()),
        )
    }

    @Test
    fun `an id with odd characters is ignored`() {
        val jar = jar("a.jar", "META-INF/gradle-plugins/a b.properties" to descriptor("p.C"))
        assertTrue(PluginDescriptors.read(listOf(jar), emptyList()).isEmpty())
    }

    @Test
    fun `locations come from the code sources of the entries`() {
        val jar = temp.resolve("x.jar")
        val entries = listOf("p.C\t${jar.toUri()}", "p.D\t", "p.E", "p.F\tnot a uri")
        assertEquals(listOf(jar), PluginDescriptors.locations(entries))
    }
}
