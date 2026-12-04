package gg.aquatic.testimpact.gradle.internal

import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppliedPluginsTest {

    @TempDir
    lateinit var temp: Path

    private fun project() = ProjectBuilder.builder().withProjectDir(temp.toFile()).build()

    @Test
    fun `a plugin applied before and one applied after the recording are both recorded with the build directory`() {
        val project = project()
        project.plugins.apply("base")
        AppliedPlugins.record(project, null)
        project.plugins.apply("java")

        val snapshot = assertNotNull(AppliedPlugins.snapshot(project.gradle, null))

        val (directory, entries) = assertNotNull(snapshot[":"])
        assertEquals(project.layout.buildDirectory.get().asFile.absolutePath, directory)
        assertTrue(entries.any { it.startsWith("org.gradle.api.plugins.BasePlugin\t") }, entries.toString())
        assertTrue(entries.any { it.startsWith("org.gradle.api.plugins.JavaPlugin\t") }, entries.toString())
    }

    @Test
    fun `a plugin applied by another plugin is recorded for the project`() {
        val project = project()
        AppliedPlugins.record(project, null)
        project.plugins.apply("java-library")

        val entries = assertNotNull(assertNotNull(AppliedPlugins.snapshot(project.gradle, null))[":"]).second

        assertTrue(entries.any { it.startsWith("org.gradle.api.plugins.JavaPlugin\t") }, entries.toString())
    }

    @Test
    fun `a build with isolated projects has no snapshot`() {
        val project = project()
        AppliedPlugins.record(project, null)
        assertNotNull(AppliedPlugins.snapshot(project.gradle, null))

        project.gradle.startParameter.projectProperties = mapOf("org.gradle.unsafe.isolated-projects" to "true")

        assertNull(AppliedPlugins.snapshot(project.gradle, null))
    }
}
