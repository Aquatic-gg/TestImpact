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
 * The fork count of the run is the number of Gradle test executors that reported, one per JVM that ran; the configured
 * `maxParallelForks` is not it, since a run can use fewer JVMs (`--max-workers=1`, a filter, fewer classes than forks).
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
    private val executors = ConcurrentHashMap.newKeySet<String>()
    private val written = AtomicBoolean(false)

    private data class Sample(val millis: Long, val result: DurationResult)

    override fun beforeSuite(suite: TestDescriptor) = Unit

    override fun afterSuite(suite: TestDescriptor, result: TestResult) {
        val parent = suite.parent
        if (parent == null) {
            finish()
            return
        }
        if (parent.parent == null && suite.className == null) executors.add(suite.name)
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
        val merged = DurationFile.merge(before as? DurationRead.Known, fresh, executors.size)
        try {
            AtomicFile.write(file, DurationFile.render(merged))
        } catch (e: IOException) {
            warn("TestImpact $taskPath: the duration history could not be written (${e.message})")
        }
    }
}
