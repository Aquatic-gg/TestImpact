package gg.aquatic.testimpact.fallback

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InputNamingTest {

    @TempDir
    lateinit var top: Path

    private val csv = "core/src/test/tables/quota.csv"

    private fun naming(
        inputs: List<String> = emptyList(),
        values: List<String> = emptyList(),
        workingDir: String = "core",
        unreadable: Boolean = false,
    ): InputNaming {
        val real = top.toRealPath()
        return InputNaming(real, inputs.map { real.resolve(it).toString() }, values.map { resolveValue(real, it) }, real.resolve(workingDir).toString(), unreadable)
    }

    /** A value that starts with `@` is a path below the repository, anything else stays as written. */
    private fun resolveValue(real: Path, value: String): String =
        if (value.startsWith("@")) "$real${File.separator}${value.substring(1)}" else value

    @Test
    fun `an input file names itself and a folder names the files below it`() {
        assertTrue(naming(inputs = listOf(csv)).names(csv))
        assertTrue(naming(inputs = listOf("core/src/test/tables")).names(csv))
        assertFalse(naming(inputs = listOf("core/src/test/tables")).names("core/src/main/other/x.csv"))
    }

    @Test
    fun `a file beside a named file in the same source set folder is named`() {
        assertTrue(naming(inputs = listOf("core/src/test/tables/a.csv")).names("core/src/test/tables/b.csv"))
        assertTrue(naming(inputs = listOf("core/src/test/a.csv")).names("core/src/test/tables/b.csv"))
    }

    @Test
    fun `a parent outside a source set does not name the files of the source tree`() {
        assertFalse(naming(inputs = listOf("core/gradle.properties")).names(csv))
        assertFalse(naming(inputs = listOf("core/build/classes/java/test")).names(csv))
    }

    @Test
    fun `a relative value resolves against the working directory and is normalised`() {
        assertTrue(naming(values = listOf("src/test/tables")).names(csv))
        assertTrue(naming(values = listOf("../core/src/test/tables/quota.csv")).names(csv))
        assertFalse(naming(values = listOf("src/test/tables"), workingDir = "other").names(csv))
    }

    @Test
    fun `resolved paths hold a relative value against the working directory, each entry of a list and archives`() {
        val real = top.toRealPath()
        val working = real.resolve("core").toString()
        val list = listOf("../a/build/libs/a.jar", "libs/x.jar").joinToString(File.pathSeparator)

        val paths = InputNaming.resolvedPaths(listOf(real.resolve("in.jar").toString()), listOf("a/build/x", list, "on"), working)

        assertTrue(real.resolve("a/build/libs/a.jar").toString() in paths, paths.toString())
        assertTrue(real.resolve("core/libs/x.jar").toString() in paths, paths.toString())
        assertTrue(real.resolve("core/a/build/x").toString() in paths, paths.toString())
        assertTrue(real.resolve("in.jar").toString() in paths, paths.toString())
        assertTrue(InputNaming.resolvedPaths(emptyList(), listOf("a/build/x"), "").isEmpty())
    }

    @Test
    fun `an absolute value and a file uri are read as paths`() {
        assertTrue(naming(values = listOf("@core/src/test/tables")).names(csv))
        val uri = top.toRealPath().resolve("core/src/test/tables").toUri().toString()
        assertTrue(naming(values = listOf(uri)).names(csv))
    }

    @Test
    fun `a checkout path with brackets and braces still narrows the declared inputs`() {
        val odd = Files.createDirectories(top.resolve("we[ir]d{x}")).toRealPath()
        val declared = odd.resolve("core/src/test/tables/quota.csv").toString()
        val working = odd.resolve("core").toString()

        val byInput = InputNaming(odd, listOf(declared), emptyList(), working, false)
        assertTrue(byInput.names(csv))
        assertFalse(byInput.names("core/src/main/other/x.csv"))

        val byValue = InputNaming(odd, emptyList(), listOf("src/test/tables"), working, false)
        assertTrue(byValue.names(csv))
        assertFalse(byValue.names("core/src/main/other/x.csv"))
    }

    @Test
    fun `a windows path is read on windows`() {
        assumeTrue(System.getProperty("os.name").lowercase().contains("windows"))
        val real = top.toRealPath().resolve("core/src/test/tables").toString()
        assertTrue(naming(values = listOf(real)).names(csv))
        assertTrue(naming(values = listOf(real.replace('\\', '/'))).names(csv))
    }

    @Test
    fun `a value that is no path names nothing`() {
        for (value in listOf("", "  ", "true", "UTF-8", "false", "a\u0000b")) {
            assertFalse(naming(values = listOf(value)).names(csv), value)
        }
    }

    @Test
    fun `a dot names the working directory and a value at or above the repository names everything`() {
        assertTrue(naming(values = listOf(".")).names(csv))
        assertFalse(naming(values = listOf("."), workingDir = "other").names(csv))
        assertTrue(naming(values = listOf("@")).names(csv))
        assertTrue(naming(values = listOf("..")).names(csv))
        assertTrue(naming(values = listOf(top.toRealPath().parent.toString())).names(csv))
    }

    @Test
    fun `a value outside the repository names nothing`() {
        val outside = Files.createTempDirectory("outside").toRealPath()
        try {
            assertFalse(naming(values = listOf(outside.toString())).names(csv))
        } finally {
            Files.deleteIfExists(outside)
        }
    }

    @Test
    fun `a list of paths names each of its parts`() {
        val sep = File.pathSeparator
        assertTrue(naming(values = listOf("x${sep}src/test/tables")).names(csv))
        assertTrue(naming(values = listOf("x,src/test/tables")).names(csv))
    }

    @Test
    fun `a glob names the files it matches and leaves the other values alone`() {
        assertTrue(naming(values = listOf("@core/src/test/tables/*.csv")).names(csv))
        assertTrue(naming(values = listOf("@core/src/test/tables/q?.csv")).names(csv))
        assertTrue(naming(values = listOf("@core/src/main/o*.csv", "src/test/tables")).names(csv))
        assertTrue(naming(values = listOf("@core/src/main/o*.csv,src/test/tables")).names(csv))
        assertFalse(naming(values = listOf("@core/src/main/o*.csv")).names(csv))
        assertFalse(naming(values = listOf("*.csv", "a*b")).names(csv))
    }

    @Test
    fun `a recursive glob names the files below its directory on every platform`() {
        assertTrue(naming(values = listOf("@core/src/test/**/quota.csv")).names(csv))
        assertTrue(naming(values = listOf("@core/src/test/tables/{a,quota}.csv")).names(csv))
        assertTrue(naming(values = listOf("@core/src/test/tables/[a-q]*.csv")).names(csv))
        assertFalse(naming(values = listOf("@core/src/main/**/quota.csv")).names(csv))
    }

    @Test
    fun `a class file or an archive names nothing`() {
        assertFalse(naming(inputs = listOf("core/src/test/tables/Lib.jar", "core/src/test/tables/A.class")).names(csv))
        assertTrue(naming(inputs = listOf("core/src/test/tables/Lib.jar", "core/src/test/tables/b.csv")).names(csv))
    }

    @Test
    fun `unreadable inputs name every file`() {
        assertTrue(naming(unreadable = true).names(csv))
        assertFalse(naming().names(csv))
    }
}
