package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.gradle.SelectionInputsService
import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.AbstractTestTask
import org.gradle.api.tasks.testing.Test

/**
 * Attaches a [DurationListener] to a Test task just before it runs. The listener is created at execution time, so the
 * task action holds only values the configuration cache can store: the duration file, the service and the test path.
 * A damaged earlier file is warned about once per build, however many listeners meet it.
 */
internal class RecordDurations(
    private val file: Provider<RegularFile>,
    private val service: Provider<SelectionInputsService>,
    private val testPath: String,
) : Action<Task> {
    override fun execute(task: Task) {
        val testTask = task as? AbstractTestTask ?: return
        val logger = task.logger
        val inputs = service.get()
        testTask.addTestListener(
            DurationListener(file.get().asFile.toPath(), testPath, (task as? Test)?.maxParallelForks ?: 0) { message ->
                if (inputs.warnOnce("durations:$testPath")) logger.warn(message)
            },
        )
    }
}
