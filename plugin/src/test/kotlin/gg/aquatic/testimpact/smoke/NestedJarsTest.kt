package gg.aquatic.testimpact.smoke

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class NestedJarsTest {
    @TempDir
    lateinit var temp: Path

    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        ZipOutputStream(bytes).use { out ->
            for ((name, content) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(content)
                out.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun jar(name: String, entries: Map<String, ByteArray>): Path {
        val file = temp.resolve(name)
        file.writeBytes(zip(entries))
        return file
    }

    private val inner = zip(mapOf("p/Impl.class" to byteArrayOf(1, 2, 3)))

    private fun expandedFiles(dir: Path): List<String> =
        dir.resolve("nested").takeIf { it.exists() }?.listDirectoryEntries("*.jar")?.map { it.fileName.toString() }.orEmpty()

    @Test
    fun `a jar with the entry is followed by its nested jar`() {
        val plugin = jar("plugin.jar", mapOf("plugin.yml" to byteArrayOf(), NestedJars.IMPLEMENTATION_ENTRY to inner))
        val dir = temp.resolve("work")

        val result = NestedJars.expand(listOf(plugin), dir)

        assertEquals(emptyList(), result.problems)
        assertEquals(2, result.elements.size)
        assertEquals(plugin, result.elements[0])
        val nested = result.elements[1]
        assertEquals(mapOf(nested to plugin), result.nestedIn)
        assertContentEquals(inner, nested.readBytes())
        assertEquals(dir.resolve("nested"), nested.parent)
    }

    @Test
    fun `the same content is the same file and is not written again`() {
        val plugin = jar("plugin.jar", mapOf(NestedJars.IMPLEMENTATION_ENTRY to inner))
        val dir = temp.resolve("work")
        val first = NestedJars.expand(listOf(plugin), dir).elements[1]
        val stamp = Files.getLastModifiedTime(first)

        val second = NestedJars.expand(listOf(plugin), dir).elements[1]

        assertEquals(first, second)
        assertEquals(stamp, Files.getLastModifiedTime(second))
    }

    @Test
    fun `changed content replaces the file of the same name`() {
        val dir = temp.resolve("work")
        val old = NestedJars.expand(listOf(jar("plugin.jar", mapOf(NestedJars.IMPLEMENTATION_ENTRY to inner))), dir).elements[1]
        val changed = zip(mapOf("p/Impl.class" to byteArrayOf(9)))

        val next = NestedJars.expand(listOf(jar("plugin.jar", mapOf(NestedJars.IMPLEMENTATION_ENTRY to changed))), dir).elements[1]

        assertEquals(old, next)
        assertContentEquals(changed, next.readBytes())
        assertEquals(listOf(next.fileName.toString()), expandedFiles(dir))
    }

    @Test
    fun `a replace that fails leaves a file named after the content and prunes the rest`() {
        val plugin = jar("plugin.jar", mapOf(NestedJars.IMPLEMENTATION_ENTRY to inner))
        val dir = temp.resolve("work")
        val blocker = dir.resolve("nested").resolve(NestedJars.stableName(plugin) + ".jar")
        blocker.resolve("held").createDirectories()

        val first = NestedJars.expand(listOf(plugin), dir).elements[1]
        val again = NestedJars.expand(listOf(plugin), dir).elements[1]

        assertTrue(first.fileName.toString().startsWith(NestedJars.stableName(plugin) + "-"))
        assertEquals(first, again)
        assertContentEquals(inner, first.readBytes())
    }

    @Test
    fun `stale parts are pruned`() {
        val plugin = jar("plugin.jar", mapOf(NestedJars.IMPLEMENTATION_ENTRY to inner))
        val dir = temp.resolve("work")
        val nested = dir.resolve("nested").createDirectories()
        val part = nested.resolve("expand123.part")
        part.writeBytes(byteArrayOf(1))

        NestedJars.expand(listOf(plugin), dir)

        assertTrue(!part.exists())
        assertEquals(1, nested.listDirectoryEntries().size)
    }

    @Test
    fun `a jar without the entry and a directory stay as they are`() {
        val plain = jar("plain.jar", mapOf("p/A.class" to byteArrayOf(1)))
        val directory = temp.resolve("classes").createDirectories()
        val dir = temp.resolve("work")

        val result = NestedJars.expand(listOf(directory, plain), dir)

        assertEquals(listOf(directory, plain), result.elements)
        assertEquals(emptyMap(), result.nestedIn)
        assertEquals(emptyList(), result.problems)
        assertEquals(emptyList(), expandedFiles(dir))
    }

    @Test
    fun `a corrupt outer jar is a problem`() {
        val broken = temp.resolve("broken.jar")
        broken.writeBytes(byteArrayOf(1, 2, 3, 4))

        val result = NestedJars.expand(listOf(broken), temp.resolve("work"))

        assertEquals(1, result.problems.size)
        assertTrue(result.problems.single().startsWith(broken.toString()))
        assertEquals(listOf(broken), result.elements)
    }

    @Test
    fun `corrupt nested bytes are a problem and no element`() {
        val plugin = jar("plugin.jar", mapOf(NestedJars.IMPLEMENTATION_ENTRY to byteArrayOf(1, 2, 3, 4, 5)))
        val dir = temp.resolve("work")

        val result = NestedJars.expand(listOf(plugin), dir)

        assertEquals(1, result.problems.size)
        assertTrue(result.problems.single().contains("!/${NestedJars.IMPLEMENTATION_ENTRY}"))
        assertEquals(listOf(plugin), result.elements)
        assertEquals(emptyList(), expandedFiles(dir))
    }

    @Test
    fun `a nested jar over the cap is a problem`() {
        val plugin = temp.resolve("plugin.jar")
        ZipOutputStream(Files.newOutputStream(plugin)).use { out ->
            out.putNextEntry(ZipEntry(NestedJars.IMPLEMENTATION_ENTRY))
            val chunk = ByteArray(1024 * 1024)
            repeat(300) { out.write(chunk) }
            out.closeEntry()
        }
        val dir = temp.resolve("work")

        val result = NestedJars.expand(listOf(plugin), dir)

        assertEquals(1, result.problems.size)
        assertTrue(result.problems.single().contains("larger than"))
        assertEquals(listOf(plugin), result.elements)
        assertEquals(emptyList(), expandedFiles(dir))
    }

    @Test
    fun `a jar inside the nested jar is not expanded`() {
        val deep = zip(mapOf("q/Deep.class" to byteArrayOf(1)))
        val nestedWithDeep = zip(mapOf(NestedJars.IMPLEMENTATION_ENTRY to deep))
        val plugin = jar("plugin.jar", mapOf(NestedJars.IMPLEMENTATION_ENTRY to nestedWithDeep))
        val dir = temp.resolve("work")

        val result = NestedJars.expand(listOf(plugin), dir)

        assertEquals(2, result.elements.size)
        assertEquals(1, expandedFiles(dir).size)
        ZipFile(result.elements[1].toFile()).use { assertTrue(it.getEntry(NestedJars.IMPLEMENTATION_ENTRY) != null) }
    }
}
