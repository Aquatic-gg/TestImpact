package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class OutputFingerprintTest {
    @TempDir
    lateinit var temp: Path

    private val calc = ChangedFile(
        ChangeStatus.MODIFIED,
        FileSnapshot("src/main/kotlin/p/Calc.kt", FileKind.SOURCE, classes = listOf("p.Calc")),
        FileSnapshot("src/main/kotlin/p/Calc.kt", FileKind.SOURCE, classes = listOf("p.Calc")),
    )

    private fun classes(): Path = Files.createDirectories(temp.resolve("classes"))

    private fun put(root: Path, name: String, text: String): Path {
        val file = root.resolve(name)
        Files.createDirectories(file.parent)
        return Files.writeString(file, text)
    }

    private fun fingerprint(root: Path, file: ChangedFile = calc): String =
        OutputFingerprint(listOf(root)).use { it.of(file) }

    @Test
    fun `the same outputs give the same fingerprint`() {
        put(classes(), "p/Calc.class", "v1")

        assertEquals(fingerprint(classes()), fingerprint(classes()))
    }

    @Test
    fun `a changed class file differs`() {
        put(classes(), "p/Calc.class", "v1")
        val before = fingerprint(classes())
        put(classes(), "p/Calc.class", "v2")

        assertNotEquals(before, fingerprint(classes()))
    }

    @Test
    fun `a changed nested or anonymous class file of the declared class differs`() {
        put(classes(), "p/Calc.class", "v1")
        put(classes(), "p/Calc\$Inner.class", "inner1")
        put(classes(), "p/Calc\$1.class", "anon1")
        val before = fingerprint(classes())

        put(classes(), "p/Calc\$Inner.class", "inner2")
        val nested = fingerprint(classes())
        put(classes(), "p/Calc\$1.class", "anon2")
        val anonymous = fingerprint(classes())

        assertNotEquals(before, nested)
        assertNotEquals(nested, anonymous)
    }

    @Test
    fun `a class of another name in the same package does not count`() {
        put(classes(), "p/Calc.class", "v1")
        put(classes(), "p/CalcOther.class", "x1")
        val before = fingerprint(classes())
        put(classes(), "p/CalcOther.class", "x2")

        assertEquals(before, fingerprint(classes()))
    }

    @Test
    fun `a class that is not compiled yet differs from a compiled one`() {
        val empty = fingerprint(classes())
        put(classes(), "p/Calc.class", "v1")

        assertNotEquals(empty, fingerprint(classes()))
    }

    @Test
    fun `a jar entry is fingerprinted`() {
        fun jar(text: String): Path {
            val file = temp.resolve("lib.jar")
            ZipOutputStream(Files.newOutputStream(file)).use { zip ->
                zip.putNextEntry(ZipEntry("p/Calc.class"))
                zip.write(text.toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("p/Calc\$Inner.class"))
                zip.write("inner".toByteArray())
                zip.closeEntry()
            }
            return file
        }
        val first = fingerprint(jar("v1"))
        val second = fingerprint(jar("v2"))

        assertEquals(first, fingerprint(jar("v1")))
        assertNotEquals(first, second)
    }

    @Test
    fun `a resource copy is fingerprinted by its resource path`() {
        val resource = ChangedFile(
            ChangeStatus.MODIFIED,
            FileSnapshot("src/main/resources/conf/app.yml", FileKind.RESOURCE, resourcePath = "conf/app.yml"),
            FileSnapshot("src/main/resources/conf/app.yml", FileKind.RESOURCE, resourcePath = "conf/app.yml"),
        )
        put(classes(), "conf/app.yml", "a: 1")
        val before = fingerprint(classes(), resource)
        put(classes(), "conf/app.yml", "a: 2")

        assertNotEquals(before, fingerprint(classes(), resource))
    }

    @Test
    fun `a file that is neither source nor resource has no output`() {
        val build = ChangedFile(ChangeStatus.MODIFIED, FileSnapshot("build.gradle.kts", FileKind.BUILD_LOGIC), null)

        assertEquals(OutputFingerprint.NONE, fingerprint(classes(), build))
    }

    @Test
    fun `an unreadable jar is opaque`() {
        val broken = Files.writeString(temp.resolve("broken.jar"), "not a zip")

        assertEquals(OutputFingerprint.OPAQUE, fingerprint(broken))
    }

    @Test
    fun `a missing root counts as no output`() {
        assertEquals(fingerprint(classes()), fingerprint(temp.resolve("missing")))
    }
}
