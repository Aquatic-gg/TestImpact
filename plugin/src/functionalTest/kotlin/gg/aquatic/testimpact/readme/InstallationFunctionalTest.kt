package gg.aquatic.testimpact.readme

import gg.aquatic.testimpact.gradle.ImpactFixture
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Applies the plugin by id and version from the staged repository, the way the Installation section of the wiki says. */
class InstallationFunctionalTest {

    @TempDir
    lateinit var projectDir: Path

    @Test
    fun `the plugin resolves by id and version from the staged repository`() {
        val staging = Path.of(property("testimpact.stagingRepository"))
        val version = property("testimpact.version")
        assertTrue(Files.isDirectory(staging), "the staged repository $staging does not exist; run publishDryRun first")
        val readme = Files.readString(Path.of(property("testimpact.docsRoot")).resolve("docs/wiki/Getting-started.md"))
        assertContains(readme, "publishDryRun", message = "the Installation section of Getting started no longer names publishDryRun")
        assertContains(readme, "version \"$version\"", message = "the Installation section of Getting started does not show version $version")

        ImpactFixture.singleModule(projectDir, pluginLine = "id(\"gg.aquatic.testimpact\") version \"$version\"")
        Files.writeString(
            projectDir.resolve("settings.gradle.kts"),
            """
            pluginManagement {
                repositories {
                    maven { url = uri("${staging.toUri()}") }
                    gradlePluginPortal()
                }
            }

            rootProject.name = "fixture"
            """.trimIndent() + "\n",
        )

        val result = GradleRunner.create()
            .withProjectDir(projectDir.toFile())
            .withArguments("testImpactReport", "--configuration-cache", "--warning-mode=fail", "--no-watch-fs", "--stacktrace")
            .forwardOutput()
            .build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":testImpactReport")?.outcome, result.output)
        assertTrue(Files.exists(projectDir.resolve("build/reports/testimpact/report.json")), "testImpactReport wrote no report.json")
    }

    private fun property(name: String): String =
        requireNotNull(System.getProperty(name)?.takeIf { it.isNotBlank() }) { "$name is not set; run the test through :plugin:functionalTest" }
}
