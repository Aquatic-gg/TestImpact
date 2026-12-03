package gg.aquatic.testimpact.durations

import com.sun.management.OperatingSystemMXBean
import gg.aquatic.testimpact.escalation.internal.EscalatedState
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.internal.SelectionFile
import gg.aquatic.testimpact.gradle.internal.SelectionGate
import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import java.lang.management.ManagementFactory
import kotlin.math.ceil

/**
 * Sets `maxParallelForks` of a Test task from the recorded durations of the classes it is about to run. It runs after the
 * task's inputs were fingerprinted, so the fork count never changes the cache key, and before the listener and the
 * orderer read it. The classes counted are the ones the run executes: the selected ones, every class when the selection
 * does not apply or the task owes a full run ([escalation] is its red memory). A task without usable history, or a decision that keeps the own count, is left untouched. Gradle
 * still caps the forks at its own `--max-workers`.
 */
internal class ApplyForks(
    private val history: Provider<RegularFile>,
    private val selection: Provider<RegularFile>,
    private val service: Provider<SelectionInputsService>,
    private val baseline: Set<String>,
    private val taskKey: String,
    private val escalation: Provider<RegularFile>? = null,
) : Action<Task> {
    override fun execute(task: Task) {
        val test = task as? Test ?: return
        val logger = task.logger
        try {
            val known = DurationFile.read(history.get().asFile.toPath()) as? DurationRead.Known
            if (known == null || known.entries.isEmpty()) {
                logger.info("TestImpact {}: no duration history yet, maxParallelForks stays {}", task.path, test.maxParallelForks)
                return
            }
            val running = running(test, known)
            val cores = Runtime.getRuntime().availableProcessors()
            val free = freeCores(cores)
            val decision = ForkPlan.decide(
                running, test.maxParallelForks, cores, free, ForkSafety.notForkSafe(known), ForkSafety.lastRunForkedRed(known),
            )
            if (decision.forks != test.maxParallelForks) test.maxParallelForks = decision.forks
            logger.info(
                "TestImpact {}: maxParallelForks {} ({}), total {} ms, longest {} ms, {} cores, {} free",
                task.path, decision.forks, decision.reason.label, running.sumOf { it.millis },
                running.maxOfOrNull { it.millis } ?: 0L, cores, free,
            )
        } catch (e: Exception) {
            if (service.get().warnOnce("forks:${task.path}")) {
                logger.warn("TestImpact {}: the fork count could not be derived, the task keeps its own ({}: {})", task.path, e.javaClass.name, e.message)
            }
        }
    }

    private fun running(test: Test, known: DurationRead.Known): List<DurationEntry> {
        val narrowed = SelectionGate.verdict(test, taskKey, service.get(), baseline) == SelectionGate.Verdict.APPLIES &&
            !(escalation != null && EscalatedState.isEscalated(test, escalation, baseline))
        val selected = if (narrowed) SelectionFile.read(selection.get().asFile.toPath()) else null
        return ForkPlan.running(known, selected.orEmpty())
    }

    private fun freeCores(cores: Int): Int {
        System.getProperty(FREE_CORES_PROPERTY)?.trim()?.toIntOrNull()?.let { return it.coerceIn(1, cores) }
        val load = (ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean)?.cpuLoad ?: return cores
        if (load.isNaN() || load < 0.0) return cores
        return ceil(cores * (1.0 - load.coerceAtMost(1.0))).toInt().coerceIn(1, cores)
    }

    internal companion object {
        /**
         * Test hook, not a setting: a whole number fixes the idle cores instead of the cpu load sample, clamped to
         * 1..cores; anything else is ignored. The functional tests set it so a busy machine cannot change the count.
         */
        const val FREE_CORES_PROPERTY = "testimpact.internal.freeCores"
    }
}
