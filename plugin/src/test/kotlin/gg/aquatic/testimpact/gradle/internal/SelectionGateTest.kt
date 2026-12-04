package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.TestImpactPlugin
import org.gradle.api.tasks.testing.Test
import org.gradle.testfixtures.ProjectBuilder
import kotlin.test.assertEquals

class SelectionGateTest {
    private val project = ProjectBuilder.builder().build()

    private val inputs: SelectionInputsService by lazy {
        project.plugins.apply(TestImpactPlugin::class.java)
        project.gradle.sharedServices.registrations.getByName(ServiceNames.selectionInputs).service.get() as SelectionInputsService
    }

    private fun testTask(): Test = project.tasks.register("test", Test::class.java).get()

    @kotlin.test.Test
    fun `a mark under another build key does not select a task of the same path`() {
        val task = testTask()
        inputs.markSelected(":test")

        assertEquals(SelectionGate.Verdict.NOT_SELECTED, SelectionGate.verdict(task, ":incl:test", inputs, emptySet()))
        assertEquals(SelectionGate.Verdict.APPLIES, SelectionGate.verdict(task, ":test", inputs, emptySet()))
    }

    @kotlin.test.Test
    fun `a request of the user still wins when the key is marked`() {
        val task = testTask()
        inputs.markSelected(":test")
        task.setTestNameIncludePatterns(listOf("p.CalcTest"))
        assertEquals(SelectionGate.Verdict.COMMAND_LINE, SelectionGate.verdict(task, ":test", inputs, emptySet()))

        val late = ProjectBuilder.builder().build().tasks.register("test", Test::class.java).get()
        late.filter.includeTest("p.CalcTest", null)
        assertEquals(SelectionGate.Verdict.LATE_FILTER, SelectionGate.verdict(late, ":test", inputs, emptySet()))
    }
}
