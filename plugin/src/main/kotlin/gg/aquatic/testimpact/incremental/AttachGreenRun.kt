package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.SelectionGate
import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import java.io.File

/**
 * Attaches a [GreenRunListener] to a Test task just before it runs, and asks the selection gate while the filter is
 * still the one the build script set: add it as the last `doFirst`, so it runs before the selection narrows the task.
 * The listener is created at execution time; the action holds only values the configuration cache can store.
 */
internal class AttachGreenRun(
    private val inputs: Provider<SelectionInputsService>,
    private val snapshotFile: File,
    private val baseline: Set<String>,
    private val taskKey: String,
) : Action<Task> {
    override fun execute(task: Task) {
        val test = task as? Test ?: return
        val service = inputs.get()
        val applies = SelectionGate.verdict(test, taskKey, service, baseline) == SelectionGate.Verdict.APPLIES
        val listener = GreenRunListener(applies, test.path)
        service.watch(snapshotFile.toPath(), listener)
        test.addTestListener(listener)
    }
}
