package gg.aquatic.testimpact.readme

import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Runs the snippets of the README on a real project, so the documented setup keeps working. */
class ReadmeUsageFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @Test
    fun `the usage and configuration snippets build a project and write the report`() {
        val readme = Files.readAllLines(readmePath())
        val usage = kotlinBlock(readme, "Usage")
        val pluginLine = usage.dropWhile { it.trim() != "plugins {" }.drop(1).takeWhile { it.trim() != "}" }
            .joinToString("\n") { it.trim() }
        assertTrue(pluginLine.startsWith("id(\""), "the plugins block of the README Usage section holds no id(...) line:\n${usage.joinToString("\n")}")
        val configuration = kotlinBlock(readme, "Configuration").joinToString("\n")

        ImpactFixture.singleModule(projectDir, pluginLine = pluginLine, extra = configuration)

        val result = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withPluginClasspath()
            .withArguments("testImpactReport", "test", "--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace")
            .forwardOutput()
            .build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":test")?.outcome, result.output)
        assertContains(result.output, "TestImpact :test:")
        assertTrue(Files.exists(projectDir.resolve("build/reports/testimpact/report.json")), "testImpactReport wrote no report.json")
    }

    @Test
    fun `the installation snippet names the registered plugin id`() {
        val install = kotlinBlock(Files.readAllLines(readmePath()), "Installation").joinToString("\n")
        val documented = assertNotNull(Regex("id\\(\"([^\"]+)\"\\)").find(install), "no id(...) in the Installation snippet").groupValues[1]

        val descriptor = "META-INF/gradle-plugins/$documented.properties"
        val stream = assertNotNull(
            javaClass.classLoader.getResourceAsStream(descriptor),
            "the README names $documented but the plugin registers no such id ($descriptor)",
        )
        val implementation = stream.use { Properties().apply { load(it) }.getProperty("implementation-class") }
        assertEquals("gg.aquatic.testimpact.gradle.TestImpactPlugin", implementation)
        assertContains(install, "version \"")
    }

    private fun kotlinBlock(lines: List<String>, section: String): List<String> {
        val start = lines.indexOfFirst { it.trim() == "## $section" }
        assertTrue(start >= 0, "README has no '## $section' section")
        val body = lines.drop(start + 1).takeWhile { !it.startsWith("## ") }
        val open = body.indexOfFirst { it.trim() == "```kotlin" }
        assertTrue(open >= 0, "README section '$section' has no kotlin code block")
        val block = body.drop(open + 1).takeWhile { it.trim() != "```" }
        assertTrue(block.size < body.size - open - 1, "README section '$section' has an unterminated code block")
        return block
    }

    private fun readmePath(): Path =
        Path.of(requireNotNull(System.getProperty("testimpact.readme")) { "testimpact.readme is not set" })
}
