package gg.aquatic.testimpact.fallback

import org.gradle.api.Task
import org.gradle.api.logging.Logging
import org.gradle.api.provider.Provider
import org.gradle.api.specs.Spec
import org.gradle.api.tasks.testing.Test

/**
 * Announces a full run to [CachedRunRecorder] and never skips the task. It is an `onlyIf` spec because that is the one
 * hook Gradle still runs for a task whose outputs are restored from the build cache; actions are not run then.
 */
internal class RecordCachedRun(
    private val check: FullRunCheck,
    private val recorder: Provider<CachedRunRecorder>,
    private val capture: FallbackCapture,
    private val taskPath: String,
) : Spec<Task> {
    override fun isSatisfiedBy(element: Task): Boolean {
        try {
            val test = element as? Test
            // A cached result cannot tell a green run from a red one that ignoreFailures turned into SUCCESS, and the
            // red memory of such a run is not restored with it.
            if (test != null && !test.ignoreFailures && check.isFull(test)) {
                val record = capture.record()
                recorder.get().plan(taskPath, capture.historyFile.toPath(), record.toolchain, record.classpath, record.config)
            }
        } catch (e: Exception) {
            Logging.getLogger(RecordCachedRun::class.java).debug("TestImpact: a cached run is not recorded ({})", e.message)
        }
        return true
    }
}
