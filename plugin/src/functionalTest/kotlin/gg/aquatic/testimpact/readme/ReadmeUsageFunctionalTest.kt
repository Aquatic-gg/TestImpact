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

/** Runs the snippets of the README and the wiki on a real project, so the documented setup keeps working. */
class ReadmeUsageFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @Test
    fun `the usage and configuration snippets build a project and write the report`() {
        val usage = kotlinBlock(page("Getting-started"), "Usage")
        val pluginLine = usage.dropWhile { it.trim() != "plugins {" }.drop(1).takeWhile { it.trim() != "}" }
            .joinToString("\n") { it.trim() }
        assertTrue(pluginLine.startsWith("id(\""), "the plugins block of the Getting started Usage section holds no id(...) line:\n${usage.joinToString("\n")}")
        val configuration = kotlinBlock(page("Configuration"), "Configuration").joinToString("\n")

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
    fun `the readme usage snippet is the one of the wiki`() {
        val readme = kotlinBlock(Files.readAllLines(docsRoot().resolve("README.md")), "Usage")
        assertEquals(kotlinBlock(page("Getting-started"), "Usage"), readme, "the README Usage snippet differs from Getting started")
    }

    @Test
    fun `the installation snippet names the registered plugin id`() {
        val install = kotlinBlock(page("Getting-started"), "Installation").joinToString("\n")
        val documented = assertNotNull(Regex("id\\(\"([^\"]+)\"\\)").find(install), "no id(...) in the Installation snippet").groupValues[1]

        val descriptor = "META-INF/gradle-plugins/$documented.properties"
        val stream = assertNotNull(
            javaClass.classLoader.getResourceAsStream(descriptor),
            "the wiki names $documented but the plugin registers no such id ($descriptor)",
        )
        val implementation = stream.use { Properties().apply { load(it) }.getProperty("implementation-class") }
        assertEquals("gg.aquatic.testimpact.gradle.TestImpactPlugin", implementation)
        assertContains(install, "version \"")
    }

    private fun kotlinBlock(lines: List<String>, section: String): List<String> {
        val start = lines.indexOfFirst { it.trim() == "## $section" || it.trim() == "# $section" }
        assertTrue(start >= 0, "no '$section' section")
        val body = lines.drop(start + 1).takeWhile { !it.startsWith("## ") }
        val open = body.indexOfFirst { it.trim() == "```kotlin" }
        assertTrue(open >= 0, "section '$section' has no kotlin code block")
        val block = body.drop(open + 1).takeWhile { it.trim() != "```" }
        assertTrue(block.size < body.size - open - 1, "section '$section' has an unterminated code block")
        return block
    }

    private fun page(name: String): List<String> = Files.readAllLines(docsRoot().resolve("docs/wiki/$name.md"))

    private fun docsRoot(): Path =
        Path.of(requireNotNull(System.getProperty("testimpact.docsRoot")) { "testimpact.docsRoot is not set" })
}
