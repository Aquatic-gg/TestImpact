package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.incremental.GreenRunListener
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult
import org.gradle.api.tasks.testing.TestResult.ResultType
import java.util.concurrent.ConcurrentHashMap

/**
 * Watches one run of a Test task per top-level class: a class that failed gets its red mark at once, and a class that
 * passed at least one test and failed none is a candidate for a green entry once the whole suite ends green.
 *
 * Callbacks arrive from several threads; the per-class sets are concurrent and are read only after the task ran.
 *
 * @property offer the keys the selection offered; null when it offered none, so the listener only writes red marks.
 */
internal class ClassOutcomeListener(
    val store: ResultStore,
    private val task: String,
    selectionApplied: Boolean,
    val offer: ResultOffer?,
) : TestListener {
    private val run = GreenRunListener(selectionApplied, task)
    private val passed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val failed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Whether the selection let the selection apply when the run started. */
    val selectionApplied: Boolean get() = run.selectionApplied

    /** True only for a root suite that started, ended green and saw no failing test. */
    val sawGreenRun: Boolean get() = run.sawGreenRun

    /** The offered keys of the classes that passed a test and failed none. */
    fun greenKeys(): Map<String, String> {
        val keys = offer?.keys ?: return emptyMap()
        return keys.filterKeys { it in passed && it !in failed }
    }

    override fun beforeSuite(suite: TestDescriptor) = run.beforeSuite(suite)

    override fun afterSuite(suite: TestDescriptor, result: TestResult) {
        run.afterSuite(suite, result)
        val className = suite.className
        if (suite.parent != null && className != null && result.resultType == ResultType.FAILURE) fail(top(className))
    }

    override fun beforeTest(testDescriptor: TestDescriptor) = Unit

    override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {
        run.afterTest(testDescriptor, result)
        val className = testDescriptor.className ?: return
        when (result.resultType) {
            ResultType.FAILURE -> fail(top(className))
            ResultType.SUCCESS -> passed.add(top(className))
            else -> Unit
        }
    }

    private fun fail(className: String) {
        if (failed.add(className)) store.markRed(className, task)
    }

    private fun top(className: String): String {
        val keys = offer?.keys
        var name = className
        while (true) {
            if (keys != null && name in keys) return name
            val cut = name.lastIndexOf('$')
            if (cut <= 0) break
            name = name.substring(0, cut)
        }
        return className.substringBefore('$')
    }
}
