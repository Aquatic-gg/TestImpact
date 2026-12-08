package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.fallback.InputNaming
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test as GradleTest
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.process.CommandLineArgumentProvider
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TestInputCaptureTest {

    @TempDir
    lateinit var temp: Path

    private val csv = "src/test/tables/quota.csv"

    private fun project(): Project =
        ProjectBuilder.builder().withProjectDir(temp.resolve("p").also(Files::createDirectories).toFile()).build()

    private fun testTask(project: Project): GradleTest = project.tasks.register("test", GradleTest::class.java).get()

    private fun names(captured: TestInputCapture.Captured, project: Project): Boolean =
        InputNaming(
            project.projectDir.toPath().toRealPath(),
            captured.inputFiles,
            captured.propertyValues,
            captured.workingDir,
            captured.unreadable != null,
        ).names(csv)

    @Test
    fun `an environment entry that holds a path names the data file below it`() {
        val project = project()
        val test = testTask(project)
        test.environment("TABLES_DIR", project.projectDir.resolve("src/test/tables").absolutePath)

        val captured = TestInputCapture.of(project, test).read()

        assertNull(captured.unreadable)
        assertTrue(names(captured, project))
    }

    @Test
    fun `a system property map value names the data file`() {
        val project = project()
        val test = testTask(project)
        test.systemProperties = mapOf("tables.file" to project.projectDir.resolve(csv).absolutePath)

        val captured = TestInputCapture.of(project, test).read()

        assertContains(captured.propertyValues, project.projectDir.resolve(csv).absolutePath)
        assertTrue(names(captured, project))
    }

    @Test
    fun `a system property that is no data file names nothing`() {
        val project = project()
        val test = testTask(project)
        test.systemProperties = mapOf("file.encoding" to "UTF-8")

        assertFalse(names(TestInputCapture.of(project, test).read(), project))
    }

    @Test
    fun `a -D argument of an argument provider names the data file`() {
        val project = project()
        val test = testTask(project)
        val file = project.projectDir.resolve(csv).absolutePath
        test.jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dtables.file=$file", "--other") })

        val captured = TestInputCapture.of(project, test).read()

        assertNull(captured.unreadable)
        assertContains(captured.propertyValues, file)
        assertTrue(names(captured, project))
    }

    @Test
    fun `an argument provider that throws is unreadable and names every data file`() {
        val project = project()
        val test = testTask(project)
        test.jvmArgumentProviders.add(CommandLineArgumentProvider { throw IllegalStateException("gone") })

        val captured = TestInputCapture.of(project, test).read()

        assertEquals(IllegalStateException::class.java.name, captured.unreadable)
        assertTrue(names(captured, project))
    }

    @Test
    fun `a system property callable that throws a checked exception is unreadable and names every data file`() {
        val project = project()
        val test = testTask(project)
        test.systemProperty("tables.dir", Callable<String> { throw IOException("gone") })

        val captured = TestInputCapture.of(project, test).read()

        assertEquals(IOException::class.java.name, captured.unreadable)
        assertTrue(names(captured, project))
    }
}
