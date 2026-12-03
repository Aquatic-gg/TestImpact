package gg.aquatic.testimpact.durations

import com.sun.management.OperatingSystemMXBean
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
 * orderer read it. A task without usable history, or a decision that keeps the own count, is left untouched. Gradle
 * still caps the forks at its own `--max-workers`.
 */
internal class ApplyForks(
    private val history: Provider<RegularFile>,
    private val selection: Provider<RegularFile>,
    private val service: Provider<SelectionInputsService>,
    private val baseline: Set<String>,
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
        val selected = if (SelectionGate.verdict(test, service.get(), baseline) == SelectionGate.Verdict.APPLIES) {
            SelectionFile.read(selection.get().asFile.toPath())
        } else {
            null
        }
        if (selected.isNullOrEmpty()) return known.entries.values.toList()
        return selected.mapNotNull { known.entries[it] }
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
