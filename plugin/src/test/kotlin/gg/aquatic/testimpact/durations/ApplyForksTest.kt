package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.escalation.internal.EscalationTestProject
import gg.aquatic.testimpact.gradle.SelectionInputsService
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test as GradleTest
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ApplyForksTest {
    @TempDir
    lateinit var temp: Path

    @AfterTest
    fun clearProperty() {
        System.clearProperty(ApplyForks.FREE_CORES_PROPERTY)
    }

    private fun file(name: String, text: String): Provider<RegularFile> {
        val path = temp.resolve(name)
        Files.writeString(path, text)
        return project.project.provider { project.project.layout.projectDirectory.file(path.toString()) }
    }

    private val project by lazy { EscalationTestProject(temp) }

    private fun history(): Provider<RegularFile> {
        val lines = listOf("A", "B", "C", "D").joinToString("") { "app.${it}Test\t10000\tgreen\t2\t1\t1\t10000\t10000\t0\t0\n" }
        return file("durations", "testimpact-durations 2\nrun=2\n$lines")
    }

    private fun applied(state: String): Int {
        assumeTrue(Runtime.getRuntime().availableProcessors() >= 2, "needs at least two cores")
        System.setProperty(ApplyForks.FREE_CORES_PROPERTY, "64")
        val test: GradleTest = project.task()
        val inputs = project.project.gradle.sharedServices.registerIfAbsent("inputsTest", SelectionInputsService::class.java) {}
        inputs.get().markSelected(test.path)
        val action = ApplyForks(
            history = history(),
            selection = file("selection", "testimpact-selection 1\nselected\napp.ATest\n"),
            service = inputs,
            baseline = emptySet(),
            taskKey = test.path,
            escalation = project.state(state),
        )
        action.execute(test)
        return test.maxParallelForks
    }

    @Test
    fun `a narrowed run counts only the selected class, which alone keeps the own count`() {
        assertEquals(1, applied(EscalationTestProject.CLEAN))
    }

    @Test
    fun `a task that owes a full run counts every recorded class and gets forks`() {
        assertEquals(minOf(4, Runtime.getRuntime().availableProcessors()), applied(EscalationTestProject.REQUIRED))
    }

    @Test
    fun `a damaged red memory counts as owed`() {
        assertEquals(minOf(4, Runtime.getRuntime().availableProcessors()), applied("garbage\n"))
    }
}
