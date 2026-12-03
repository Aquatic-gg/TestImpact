package gg.aquatic.testimpact.incremental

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

    private fun process(windows: Boolean, arguments: List<String> = arguments()) = BaselineCommand.process(
        Paths.get("gradle-home"), windows, Paths.get("guh"), Paths.get("jdk"), Paths.get("target"), arguments,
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
    fun `the launcher is the distribution script of the platform`() {
        val windows = process(windows = true)
        assertEquals(Paths.get("gradle-home", "bin", "gradle.bat").toString(), windows.command.first())
        val unix = process(windows = false)
        assertEquals(Paths.get("gradle-home", "bin", "gradle").toString(), unix.command.first())
        for (spec in listOf(windows, unix)) {
            assertTrue("--no-daemon" in spec.command)
            assertEquals(Paths.get("guh").toString(), spec.command[spec.command.indexOf("--gradle-user-home") + 1])
            assertTrue("-Dorg.gradle.vfs.watch=false" in spec.command)
            assertEquals(Paths.get("jdk").toString(), spec.environment["JAVA_HOME"])
            assertEquals(Paths.get("target"), spec.workingDir)
            assertEquals(arguments(), spec.command.takeLast(arguments().size))
        }
    }

    @Test
    fun `quotes and percent signs are refused on Windows only`() {
        for (bad in listOf("-PtestImpact.baseRef=a\"b", "-PtestImpact.baseRef=%PATH%", "x\u0007y")) {
            assertFailsWith<IllegalArgumentException>(bad) { process(windows = true, arguments = listOf("test", bad)) }
            process(windows = false, arguments = listOf("test", bad))
        }
        val path: Path = Paths.get("odd%dir")
        assertFailsWith<IllegalArgumentException> {
            BaselineCommand.process(path, true, Paths.get("guh"), Paths.get("jdk"), Paths.get("target"), arguments())
        }
    }
}
