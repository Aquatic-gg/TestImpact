package gg.aquatic.testimpact.incremental

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BaselineCommandTest {
    private fun arguments(
        tasks: List<String> = listOf("test"),
        baseRef: String? = null,
        offline: Boolean = false,
        init: List<String> = emptyList(),
    ) = BaselineCommand.buildArguments(tasks, baseRef, offline, init)

    @TempDir
    lateinit var temp: Path

    private fun distribution(vararg jars: String): Path {
        val lib = Files.createDirectories(temp.resolve("dist-${jars.joinToString("-")}").resolve("lib"))
        for (jar in jars) Files.createFile(lib.resolve(jar))
        return lib.parent
    }

    private fun process(home: Path, windows: Boolean, arguments: List<String> = arguments()) = BaselineCommand.process(
        home, windows, Paths.get("guh"), Paths.get("jdk"), Paths.get("target"), arguments,
    )

    @Test
    fun `every task is followed by rerun and the properties are set`() {
        val result = arguments(tasks = listOf("test", ":b:test"))
        assertEquals(listOf("test", "--rerun", ":b:test", "--rerun"), result.take(4))
        assertTrue("-PtestImpact=auto" in result)
        assertTrue("-PtestImpact.incremental=true" in result)
        assertTrue("-PtestImpact.resultCache=false" in result)
        assertTrue("--console=plain" in result)
    }

    @Test
    fun `base ref offline and init scripts are forwarded only when given`() {
        val plain = arguments()
        assertTrue(plain.none { it.startsWith("-PtestImpact.baseRef") })
        assertFalse("--offline" in plain)
        assertFalse("--init-script" in plain)

        val full = arguments(baseRef = "origin/dev", offline = true, init = listOf("a.gradle", "b.gradle"))
        assertTrue("-PtestImpact.baseRef=origin/dev" in full)
        assertTrue("--offline" in full)
        assertEquals(listOf("--init-script", "a.gradle", "--init-script", "b.gradle"), full.drop(full.indexOf("--init-script")))
    }

    @Test
    fun `a task name or base ref that could be an option is refused`() {
        for (bad in listOf("-x", "--rerun", "", "a b", "test;rm", "a::b", "test\n")) {
            assertFailsWith<IllegalArgumentException>(bad) { arguments(tasks = listOf(bad)) }
        }
        assertFailsWith<IllegalArgumentException> { arguments(tasks = emptyList()) }
        assertFailsWith<IllegalArgumentException> { arguments(tasks = List(33) { "t$it" }) }
        assertEquals(32,arguments(tasks = List(32) { "t$it" }).count { it == "--rerun" })
        for (bad in listOf("-x", "", "a\nb")) {
            assertFailsWith<IllegalArgumentException>(bad) { arguments(baseRef = bad) }
        }
    }

    @Test
    fun `the JVM starts the Gradle cli jar and no script`() {
        val home = distribution("gradle-gradle-cli-main-9.9.1.jar")
        for (windows in listOf(true, false)) {
            val spec = process(home, windows)
            val java = Paths.get("jdk", "bin", if (windows) "java.exe" else "java").toString()
            assertEquals(java, spec.command.first())
            assertEquals(home.resolve("lib").resolve("gradle-gradle-cli-main-9.9.1.jar").toString(), spec.command[spec.command.indexOf("-jar") + 1])
            assertTrue(spec.command.none { it.endsWith("gradle.bat") || it.endsWith("cmd.exe") || it == "/c" })
            assertTrue("--no-daemon" in spec.command)
            assertEquals(Paths.get("guh").toString(), spec.command[spec.command.indexOf("--gradle-user-home") + 1])
            assertTrue("-Dorg.gradle.vfs.watch=false" in spec.command)
            assertEquals(Paths.get("jdk").toString(), spec.environment["JAVA_HOME"])
            assertEquals(Paths.get("target"), spec.workingDir)
            assertEquals(arguments(), spec.command.takeLast(arguments().size))
        }
    }

    @Test
    fun `an older distribution is started through its launcher jar and main class`() {
        val home = distribution("gradle-launcher-8.9.jar")

        val command = process(home, windows = false).command

        assertEquals(home.resolve("lib").resolve("gradle-launcher-8.9.jar").toString(), command[command.indexOf("-classpath") + 1])
        assertEquals("org.gradle.launcher.GradleMain", command[command.indexOf("-classpath") + 2])
    }

    @Test
    fun `a distribution without a launcher jar is refused`() {
        assertFailsWith<IllegalArgumentException> { process(distribution("unrelated.jar"), windows = false) }
        assertFailsWith<IllegalArgumentException> { process(temp.resolve("missing"), windows = false) }
    }

    @Test
    fun `characters a shell would act on stay inside one argument`() {
        val ref = "-PtestImpact.baseRef=origin/release/R&D|x<y>z^w"
        val spec = process(distribution("gradle-gradle-cli-main-9.9.1.jar"), windows = true, arguments = listOf("test", ref))

        assertEquals(listOf("test", ref), spec.command.takeLast(2))
        assertEquals(1, spec.command.count { it == ref })
        assertTrue(spec.command.first().endsWith("java.exe"))
    }

    @Test
    fun `a gradle home with shell characters is only a path argument`() {
        val home = Files.createDirectories(temp.resolve("R&D %PATH% ^x")).also {
            Files.createDirectories(it.resolve("lib")).resolve("gradle-gradle-cli-main-9.9.1.jar").let(Files::createFile)
        }

        val command = process(home, windows = true).command

        assertEquals(home.resolve("lib").resolve("gradle-gradle-cli-main-9.9.1.jar").toString(), command[command.indexOf("-jar") + 1])
    }
}
