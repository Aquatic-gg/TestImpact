package gg.aquatic.testimpact.escalation

import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import java.util.concurrent.ConcurrentHashMap

/**
 * Carries the outcome of each quick phase to the Test task that follows it within one build. The quick task and the
 * Test task are ordered by `dependsOn`, so the outcome is in place before it is asked for; it is dropped when the build
 * ends.
 */
internal abstract class EscalationService : BuildService<BuildServiceParameters.None>, AutoCloseable {
    private val outcomes = ConcurrentHashMap<String, QuickOutcome>()

    /** Records how the quick phase of the Test task [taskKey] (its build-tree path, `:incl:test`) ended. */
    fun quickFinished(taskKey: String, failures: Set<String>, unknown: Boolean, notRun: Int? = null) {
        outcomes[taskKey] = QuickOutcome(failures.toSortedSet(), unknown, notRun)
    }

    /** The outcome of the quick phase of [taskKey], or null when it did not run to its end in this build. */
    fun quickOutcome(taskKey: String): QuickOutcome? = outcomes[taskKey]

    /** The red classes of the quick phase of [taskKey]; empty when it was green or did not run. */
    fun quickFailures(taskKey: String): Set<String> = outcomes[taskKey]?.failures ?: emptySet()

    override fun close() {
        outcomes.clear()
    }
}
