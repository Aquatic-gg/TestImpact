package gg.aquatic.testimpact.incremental

import org.gradle.api.tasks.testing.TestResult.ResultType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GreenRunListenerTest {
    private val root = TestEvents.descriptor()
    private val child = TestEvents.descriptor(root)

    private fun run(type: ResultType = ResultType.SUCCESS, count: Long = 3, failure: Throwable? = null, begin: Boolean = true): GreenRunListener {
        val listener = GreenRunListener(true, ":test")
        if (begin) listener.beforeSuite(root)
        listener.afterSuite(root, TestEvents.result(type, count, failure))
        return listener
    }

    @Test
    fun `a root suite that succeeded is green`() = assertTrue(run().sawGreenRun)

    @Test
    fun `a suite that never started is not green`() = assertFalse(run(begin = false).sawGreenRun)

    @Test
    fun `a failed or skipped root is not green`() {
        assertFalse(run(ResultType.FAILURE).sawGreenRun)
        assertFalse(run(ResultType.SKIPPED).sawGreenRun)
    }

    @Test
    fun `a root with an exception is not green`() = assertFalse(run(failure = IllegalStateException("jvm crashed")).sawGreenRun)

    @Test
    fun `a run without tests is not green`() = assertFalse(run(count = 0).sawGreenRun)

    @Test
    fun `a failing test spoils the run`() {
        val listener = GreenRunListener(true, ":test")
        listener.beforeSuite(root)
        listener.afterTest(child, TestEvents.result(ResultType.FAILURE, 1))
        listener.afterSuite(root, TestEvents.result(ResultType.SUCCESS))

        assertFalse(listener.sawGreenRun)
    }

    @Test
    fun `a child suite does not decide the run`() {
        val listener = GreenRunListener(true, ":test")
        listener.beforeSuite(root)
        listener.afterSuite(child, TestEvents.result(ResultType.SUCCESS))

        assertFalse(listener.sawGreenRun)
    }
}
