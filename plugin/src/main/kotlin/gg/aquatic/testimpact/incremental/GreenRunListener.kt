package gg.aquatic.testimpact.incremental

import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult

/**
 * Watches one run of a Test task and tells whether the whole suite finished green: the root suite started, ended with
 * success and no exception (a crashed test JVM sets one), ran at least one test, and no test failed on the way.
 *
 * Callbacks may arrive from several threads; each field is a single flag.
 *
 * @property selectionApplied whether the selection gate let the selection apply when the run started.
 * @property task the path of the Test task the run belongs to, so a listener another task registered under the same
 * snapshot file is never mistaken for it.
 */
internal class GreenRunListener(val selectionApplied: Boolean, val task: String) : TestListener {
    @Volatile
    private var started = false

    @Volatile
    private var green = false

    @Volatile
    private var failed = false

    /** True only for a root suite that started, ended green and saw no failing test. */
    val sawGreenRun: Boolean get() = started && green && !failed

    override fun beforeSuite(suite: TestDescriptor) {
        if (suite.parent == null) started = true
    }

    override fun afterSuite(suite: TestDescriptor, result: TestResult) {
        if (suite.parent != null) return
        green = result.resultType == TestResult.ResultType.SUCCESS && result.exception == null && result.testCount > 0
    }

    override fun beforeTest(testDescriptor: TestDescriptor) = Unit

    override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {
        if (result.resultType == TestResult.ResultType.FAILURE) failed = true
    }
}
