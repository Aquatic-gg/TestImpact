package gg.aquatic.testimpact.durations

import gg.aquatic.testimpact.escalation.state.ClassNames
import gg.aquatic.testimpact.gradle.internal.AtomicFile
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records how long each class of one Test task run took and writes it into the duration file once, when the root suite
 * ends. A class suite counts under its outer class, since the selection names outer classes; of several suites of one
 * class the longest counts, and the worst result. A class that finished before a crash is still written, because the
 * root suite reports the end of a broken run too; without a root event nothing is written.
 *
 * Callbacks may arrive from several threads: the work per event is one map update, and the file is read, merged and
 * written once.
 *
 * The fork count of the run is the peak number of Gradle test executors running at once (one per JVM): +1 when an
 * executor suite starts, -1 when it ends. JVMs that run one after another (`forkEvery`, a single worker) count as 1; the
 * configured `maxParallelForks` is not it. An executor end seen without its start counts as one JVM beside those running.
 * A run that reported none records 0, unknown.
 *
 * @param warn receives the one warning of a damaged earlier file; the caller decides how often it may appear.
 */
internal class DurationListener(
    private val file: Path,
    private val taskPath: String,
    private val warn: (String) -> Unit,
) : TestListener {
    private val classes = ConcurrentHashMap<String, Sample>()
    private val running = HashSet<String>()
    private var peak = 0
    private val written = AtomicBoolean(false)

    private data class Sample(val millis: Long, val result: DurationResult)

    override fun beforeSuite(suite: TestDescriptor) {
        if (isExecutor(suite)) {
            synchronized(running) {
                running.add(suite.name)
                peak = maxOf(peak, running.size)
            }
        }
    }

    private fun isExecutor(suite: TestDescriptor): Boolean {
        val parent = suite.parent ?: return false
        return parent.parent == null && suite.className == null
    }

    override fun afterSuite(suite: TestDescriptor, result: TestResult) {
        val parent = suite.parent
        if (parent == null) {
            finish()
            return
        }
        if (isExecutor(suite)) {
            synchronized(running) {
                // An end without an observed start still proves one JVM next to those running now.
                if (!running.remove(suite.name)) peak = maxOf(peak, running.size + 1)
            }
        }
        val name = suite.className ?: return
        val millis = (result.endTime - result.startTime).coerceAtLeast(0)
        val outcome = when (result.resultType) {
            TestResult.ResultType.FAILURE -> DurationResult.RED
            TestResult.ResultType.SKIPPED -> DurationResult.SKIPPED
            else -> DurationResult.GREEN
        }
        classes.merge(ClassNames.outer(name), Sample(millis, outcome)) { a, b ->
            Sample(maxOf(a.millis, b.millis), maxOf(a.result, b.result))
        }
    }

    override fun beforeTest(testDescriptor: TestDescriptor) = Unit

    override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) = Unit

    private fun finish() {
        if (!written.compareAndSet(false, true)) return
        if (classes.isEmpty()) return
        val before = DurationFile.read(file)
        if (before is DurationRead.Damaged) {
            warn("TestImpact $taskPath: the duration history could not be read, it is ignored and rewritten")
        }
        val fresh = classes.map { (name, sample) -> DurationEntry(name, sample.millis, sample.result, 0) }
        val merged = DurationFile.merge(before as? DurationRead.Known, fresh, synchronized(running) { peak })
        try {
            AtomicFile.write(file, DurationFile.render(merged))
        } catch (e: IOException) {
            warn("TestImpact $taskPath: the duration history could not be written (${e.message})")
        }
    }
}
