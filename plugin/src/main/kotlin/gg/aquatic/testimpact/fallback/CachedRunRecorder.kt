package gg.aquatic.testimpact.fallback

import org.gradle.api.logging.Logging
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.tooling.events.FinishEvent
import org.gradle.tooling.events.OperationCompletionListener
import org.gradle.tooling.events.task.TaskFinishEvent
import org.gradle.tooling.events.task.TaskSuccessResult
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Writes the history marker for a full run that Gradle restored from the build cache. No action of the task runs then,
 * so [RecordHistory] cannot. The task announces a full run with [plan] while its `onlyIf` specs are evaluated, and the
 * task finish event says whether it was restored from the cache. A task that was up to date, executed, skipped or
 * failed writes nothing here. Plans are keyed by the build-tree path of the task (`:incl:test` for an included build),
 * which is what the finish event reports, so builds of a composite never meet. Two plans for one path still cancel each
 * other: a marker for the wrong build would hide tests.
 */
internal abstract class CachedRunRecorder : BuildService<BuildServiceParameters.None>, OperationCompletionListener, AutoCloseable {
    private class Plan(val historyFile: Path, val record: RunRecord, val ambiguous: Boolean)

    private val plans = ConcurrentHashMap<String, Plan>()

    fun plan(taskPath: String, historyFile: Path, toolchain: String?, classpath: String? = null, config: String? = null) {
        plans.merge(taskPath, Plan(historyFile, RunRecord(toolchain, classpath, config), false)) { first, _ ->
            Plan(first.historyFile, first.record, true)
        }
    }

    override fun onFinish(event: FinishEvent) {
        try {
            val finished = event as? TaskFinishEvent ?: return
            val plan = plans.remove(finished.descriptor.taskPath) ?: return
            val result = finished.result
            if (plan.ambiguous || result !is TaskSuccessResult || !result.isFromCache) return
            if (!RunHistory.write(plan.historyFile, plan.record)) {
                Logging.getLogger(CachedRunRecorder::class.java)
                    .warn("TestImpact {}: the history could not be written to {}, the next run is a full run", finished.descriptor.taskPath, plan.historyFile)
            }
        } catch (e: RuntimeException) {
            Logging.getLogger(CachedRunRecorder::class.java)
                .warn("TestImpact: a cached run could not be recorded, the next run is a full run ({}: {})", e.javaClass.name, e.message)
        }
    }

    override fun close() {
        plans.clear()
    }
}
