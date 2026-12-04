package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.escalation.state.RedStateFile
import gg.aquatic.testimpact.escalation.state.RunResult
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.FilterFingerprint
import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.api.logging.Logging
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import java.io.File

/**
 * Runs after a Test task finished and records the classes that passed as green entries of the result store, but only
 * when nothing doubts the run: the selection gate let the selection apply, the whole suite ended green with no failing
 * test, no red memory is owed, and the filter is the one the keys were computed under. A class needs at least one passed
 * test. A red, timed-out or interrupted task throws before this action; a task that is up to date or skipped runs none.
 * It never fails the build.
 */
internal class RecordResults(
    private val inputs: Provider<SelectionInputsService>,
    private val stateFile: File,
    private val taskKey: String,
) : Action<Task> {
    override fun execute(task: Task) {
        val test = task as? Test ?: return
        val logger = Logging.getLogger(RecordResults::class.java)
        try {
            val recorded = record(test, inputs.get())
            if (recorded > 0) logger.info("TestImpact {}: {} class(es) recorded in the result cache", test.path, recorded)
        } catch (e: Exception) {
            logger.warn("TestImpact {}: the results could not be recorded ({}: {})", test.path, e.javaClass.simpleName, e.message)
        }
    }

    /** @return how many classes were recorded. */
    internal fun record(test: Test, service: SelectionInputsService): Int {
        val listener = service.watchedResults(taskKey) ?: return 0
        val offer = listener.offer ?: return 0
        if (!listener.selectionApplied || !listener.sawGreenRun) return 0
        val red = RedStateFile.read(stateFile.toPath())
        if (red.fullRunRequired || red.unknownFailure || red.isCorrupt() || (red.lastResult != null && red.lastResult != RunResult.GREEN)) {
            return 0
        }
        if (FilterFingerprint.of(test) != offer.filter) return 0
        val keys = listener.greenKeys()
        keys.values.forEach { listener.store.recordGreen(it, test.path) }
        return keys.size
    }
}
