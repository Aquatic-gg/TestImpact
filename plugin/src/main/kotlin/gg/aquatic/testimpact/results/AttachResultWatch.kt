package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.SelectionGate
import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import java.io.File

/**
 * Attaches a [ClassOutcomeListener] to a Test task just before it runs, and asks the selection gate while the filter is
 * still the one the build script set: add it as the last `doFirst`, so it runs before the selection narrows the task.
 * The action holds only values the configuration cache can store.
 */
internal class AttachResultWatch(
    private val inputs: Provider<SelectionInputsService>,
    private val gradleUserHome: File,
    private val projectDir: File,
    private val baseline: Set<String>,
    private val taskKey: String,
) : Action<Task> {
    override fun execute(task: Task) {
        val test = task as? Test ?: return
        val service = inputs.get()
        val store = service.resultStore(gradleUserHome.toPath(), projectDir.toPath()) ?: return
        val applies = SelectionGate.verdict(test, taskKey, service, baseline) == SelectionGate.Verdict.APPLIES
        val listener = ClassOutcomeListener(store, test.path, applies, service.resultOffer(taskKey))
        service.watchResults(taskKey, listener)
        test.addTestListener(listener)
    }
}
