package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.gradle.TestImpactBaselineTask
import gg.aquatic.testimpact.gradle.TestImpactExtension
import org.gradle.testfixtures.ProjectBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class BaselineTasksTest {

    private fun task(configure: (TestImpactExtension) -> Unit): TestImpactBaselineTask {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("gg.aquatic.testimpact")
        configure(project.extensions.getByType(TestImpactExtension::class.java))
        return project.tasks.getByName(BaselineTasks.TASK_NAME) as TestImpactBaselineTask
    }

    @Test
    fun `the base ref of the testImpact block reaches the baseline task`() {
        val task = task { it.baseRef.set("origin/develop") }

        assertEquals("origin/develop", task.outerBaseRef.get())
    }

    @Test
    fun `without a configured base ref the task passes none`() {
        assertFalse(task { }.outerBaseRef.isPresent)
    }
}
