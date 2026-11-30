package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.escalation.EscalationFixture
import groovy.json.JsonSlurper
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `testImpactReport` shows the red memory of a Test task from its state file and never changes the file. */
class ReportRedMemoryFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    private fun runner(vararg args: String): GradleRunner = GradleRunner.create()
        .withProjectDir(projectDir.toFile())
        .withPluginClasspath()
        .withArguments(args.toList() + listOf("--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace"))
        .forwardOutput()

    private fun report(): BuildResult = runner("testImpactReport").build()

    @Suppress("UNCHECKED_CAST")
    private fun tasks(): List<Map<String, Any?>> {
        val file = projectDir.resolve("build/reports/testimpact/report.json")
        return (JsonSlurper().parseText(Files.readString(file)) as Map<String, Any?>)["tasks"] as List<Map<String, Any?>>
    }

    @Suppress("UNCHECKED_CAST")
    private fun memory(): Map<String, Any?> = tasks().single { it["path"] == ":test" }["redMemory"] as Map<String, Any?>

    private fun text(): String = Files.readString(projectDir.resolve("build/reports/testimpact/report.txt"))

    private fun stateFile(): Path = projectDir.resolve("build/testimpact/escalation/test.state")

    @Test
    fun `a task without a state file is reported as none`() {
        EscalationFixture.singleModule(projectDir)

        report()

        val memory = memory()
        assertEquals("none", memory["state"])
        assertEquals(false, memory["verdict"])
        assertEquals(false, memory["fullRunRequired"])
        assertContains(text(), "red memory: none")
        assertFalse(Files.exists(stateFile()), "the report must not create the state file")
    }

    @Test
    fun `a red build is reported with its red class and a full run owed`() {
        EscalationFixture.singleModule(projectDir)
        EscalationFixture.calc(projectDir, 1)
        runner("-PtestImpact=full", "test").buildAndFail()
        val before = Files.readString(stateFile())

        val result = report()

        assertEquals(TaskOutcome.SUCCESS, result.task(":testImpactReport")?.outcome, result.output)
        val memory = memory()
        assertEquals("known", memory["state"])
        assertEquals(true, memory["fullRunRequired"])
        assertEquals(false, memory["verdict"])
        assertEquals("red", memory["lastResult"])
        assertEquals(listOf("app.CalcTest"), memory["red"])
        assertContains(text(), "red memory: full run required, last full red, red: app.CalcTest")
        assertEquals(before, Files.readString(stateFile()), "the report must not change the state file")
        assertEquals(1, tasks().size, "the quick task stays out of the report")
    }

    @Test
    fun `a green full run is reported as a verdict`() {
        EscalationFixture.singleModule(projectDir)
        EscalationFixture.calc(projectDir, 0)
        runner("-PtestImpact=full", "test").build()

        report()

        val memory = memory()
        assertEquals("known", memory["state"])
        assertEquals(true, memory["verdict"])
        assertEquals(false, memory["fullRunRequired"])
        assertEquals(emptyList<String>(), memory["red"])
        assertContains(text(), "red memory: verdict green (last full run green, nothing owed)")
    }

    @Test
    fun `a damaged state file is reported as damaged, no verdict, and the report succeeds`() {
        EscalationFixture.singleModule(projectDir)
        Files.createDirectories(stateFile().parent)
        Files.writeString(stateFile(), "this is not a state file\n")

        val result = report()

        assertEquals(TaskOutcome.SUCCESS, result.task(":testImpactReport")?.outcome, result.output)
        val memory = memory()
        assertEquals("damaged", memory["state"])
        assertEquals(true, memory["fullRunRequired"])
        assertEquals(false, memory["verdict"])
        assertContains(text(), "red memory: damaged, a full run is owed, no verdict")
    }

    @Test
    fun `two reports on the same tree are equal apart from the durations`() {
        EscalationFixture.singleModule(projectDir)
        EscalationFixture.calc(projectDir, 1)
        runner("-PtestImpact=full", "test").buildAndFail()
        val json = projectDir.resolve("build/reports/testimpact/report.json")
        val durations = Regex(""""durationsMs":\s*\{[^}]*\}""")

        report()
        val first = durations.replace(Files.readString(json), "")
        report()
        val second = durations.replace(Files.readString(json), "")

        assertTrue(first.contains("redMemory"))
        assertEquals(first, second)
    }
}
