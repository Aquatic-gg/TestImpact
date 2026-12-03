package gg.aquatic.testimpact.escalation.internal

import gg.aquatic.testimpact.escalation.EscalationService
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RedStateFile
import gg.aquatic.testimpact.escalation.state.RunPhase
import gg.aquatic.testimpact.escalation.state.RunResult
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestResult
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RedListenerTest {
    @TempDir
    lateinit var temp: Path

    private val warnings = mutableListOf<String>()

    private fun descriptor(className: String?, parent: TestDescriptor?, name: String? = null): TestDescriptor =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TestDescriptor::class.java)) { _, method, _ ->
            when (method.name) {
                "getClassName" -> className
                "getParent" -> parent
                "getName", "getDisplayName" -> name ?: className ?: "root"
                "isComposite" -> false
                "toString" -> "descriptor"
                else -> null
            }
        } as TestDescriptor

    private fun result(type: TestResult.ResultType, exception: Throwable? = null): TestResult =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TestResult::class.java)) { _, method, _ ->
            when (method.name) {
                "getResultType" -> type
                "getException" -> exception
                "getStartTime", "getEndTime", "getTestCount", "getSuccessfulTestCount", "getFailedTestCount", "getSkippedTestCount" -> 0L
                else -> null
            }
        } as TestResult

    private val root = descriptor(null, null)
    private val failed = result(TestResult.ResultType.FAILURE)
    private val passed = result(TestResult.ResultType.SUCCESS)

    private fun service(): EscalationService {
        val project = ProjectBuilder.builder().build()
        return project.gradle.sharedServices
            .registerIfAbsent(EscalationServiceName.value, EscalationService::class.java) {}.get()
    }

    private fun listener(
        phase: RunPhase,
        service: EscalationService? = null,
        file: Path = temp.resolve("t.state"),
        stops: Boolean = false,
    ) = RedListener(file, { phase }, ":test", service, { warnings.add(it) }, stops)

    private fun owe(vararg red: String) = Files.writeString(
        temp.resolve("t.state"),
        RedStateFile.render(RedState(true, red.toSet(), false, RunPhase.FULL, RunResult.RED)),
    )

    private fun stateOf(file: Path = temp.resolve("t.state")): RedState = RedStateFile.read(file)

    @Test
    fun `a failed test records its outer class`() {
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        val suite = descriptor("app.CalcTest", root)
        listener.afterTest(descriptor("app.CalcTest", suite), failed)
        listener.afterTest(descriptor("app.OtherTest", suite), passed)
        listener.afterSuite(root, failed)
        assertEquals(RedState(true, setOf("app.CalcTest"), false, RunPhase.FULL, RunResult.RED), stateOf())
    }

    @Test
    fun `a failure under a name the file cannot hold is written as an unknown failure`() {
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        val suite = descriptor("Login\nworks", root)
        listener.afterTest(descriptor("Login\nworks", suite), failed)
        listener.afterTest(descriptor("app.CalcTest", descriptor("app.CalcTest", root)), failed)
        listener.afterSuite(root, failed)
        val state = stateOf()
        assertFalse(state.isCorrupt())
        assertEquals(setOf("app.CalcTest"), state.red)
        assertTrue(state.unknownFailure)
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `a class whose simple name starts with a dollar is recorded whole and folds its nested classes`() {
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        listener.afterTest(descriptor("app.\$Odd name", descriptor("app.\$Odd name", root)), failed)
        listener.afterTest(descriptor("app.\$Odd\$Inner", descriptor("app.\$Odd\$Inner", root)), failed)
        listener.afterTest(descriptor("Plain\$Inner", descriptor("Plain\$Inner", root)), failed)
        listener.afterSuite(root, failed)
        assertEquals(setOf("app.\$Odd name", "app.\$Odd", "Plain"), stateOf().red)
    }

    @Test
    fun `a failing class with spaces and parentheses is recorded by name`() {
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        val name = "app.Calc (1) says y"
        listener.afterTest(descriptor(name, descriptor(name, root)), failed)
        listener.afterSuite(root, failed)
        val state = stateOf()
        assertEquals(setOf(name), state.red)
        assertFalse(state.unknownFailure)
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `a nested class counts for its outer class`() {
        val listener = listener(RunPhase.PARTIAL)
        listener.beforeSuite(root)
        listener.afterTest(descriptor("app.Outer\$Inner", descriptor("app.Outer\$Inner", root)), failed)
        listener.afterSuite(root, failed)
        assertEquals(setOf("app.Outer"), stateOf().red)
    }

    @Test
    fun `a class whose set-up failed is red`() {
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        listener.afterSuite(descriptor("app.SetupTest", root), failed)
        listener.afterSuite(root, failed)
        val state = stateOf()
        assertEquals(setOf("app.SetupTest"), state.red)
        assertFalse(state.unknownFailure)
    }

    @Test
    fun `a failure without a class is unknown`() {
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        listener.afterSuite(root, failed)
        val state = stateOf()
        assertTrue(state.unknownFailure)
        assertTrue(state.fullRunRequired)
        assertTrue(state.red.isEmpty())
    }

    @Test
    fun `a run that broke behind a red class is unknown as well`() {
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        listener.afterTest(descriptor("app.CalcTest", descriptor("app.CalcTest", root)), failed)
        listener.afterSuite(root, result(TestResult.ResultType.FAILURE, IllegalStateException("test JVM exited")))
        val state = stateOf()
        assertEquals(setOf("app.CalcTest"), state.red)
        assertTrue(state.unknownFailure)
        assertTrue(state.fullRunRequired)
    }

    @Test
    fun `a test without a class name is unknown`() {
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        listener.afterTest(descriptor(null, root), failed)
        listener.afterSuite(root, failed)
        assertTrue(stateOf().unknownFailure)
    }

    @Test
    fun `the start writes running and keeps what was owed`() {
        val file = temp.resolve("t.state")
        Files.writeString(file, RedStateFile.render(RedState(true, setOf("a.A"), false, RunPhase.FULL, RunResult.RED)))
        listener(RunPhase.QUICK).beforeSuite(root)
        assertEquals(RedState(true, setOf("a.A"), false, RunPhase.QUICK, RunResult.RUNNING), stateOf())
    }

    @Test
    fun `a green full run clears the memory`() {
        val file = temp.resolve("t.state")
        Files.writeString(file, RedStateFile.render(RedState(true, setOf("a.A"), false, RunPhase.QUICK, RunResult.GREEN)))
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        listener.afterSuite(root, passed)
        assertTrue(stateOf().isVerdict())
    }

    @Test
    fun `a corrupt file warns once and requires a full run`() {
        Files.writeString(temp.resolve("t.state"), "garbage")
        val listener = listener(RunPhase.QUICK)
        listener.beforeSuite(root)
        listener.afterSuite(root, passed)
        assertEquals(1, warnings.size)
        val state = stateOf()
        assertTrue(state.fullRunRequired)
        assertTrue(state.unknownFailure)
        assertEquals(RunPhase.QUICK, state.lastPhase)
    }

    @Test
    fun `the end writes once`() {
        val file = temp.resolve("t.state")
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        listener.afterTest(descriptor("app.A", root), failed)
        listener.afterSuite(root, failed)
        val first = Files.readString(file)
        listener.afterTest(descriptor("app.B", root), failed)
        listener.afterSuite(root, failed)
        assertEquals(first, Files.readString(file))
    }

    @Test
    fun `a quick outcome is reported to the service`() {
        val service = service()
        val listener = listener(RunPhase.QUICK, service)
        listener.beforeSuite(root)
        listener.afterTest(descriptor("app.A", root), failed)
        assertNull(service.quickOutcome(":test"))
        listener.afterSuite(root, failed)
        val outcome = assertNotNull(service.quickOutcome(":test"))
        assertEquals(setOf("app.A"), outcome.failures)
        assertTrue(outcome.red)
    }

    @Test
    fun `other phases do not report to the service`() {
        val service = service()
        val listener = listener(RunPhase.FULL, service)
        listener.beforeSuite(root)
        listener.afterSuite(root, passed)
        assertNull(service.quickOutcome(":test"))
    }

    @Test
    fun `a green quick run reports an empty outcome`() {
        val service = service()
        val listener = listener(RunPhase.QUICK, service)
        listener.beforeSuite(root)
        listener.afterSuite(root, passed)
        assertFalse(assertNotNull(service.quickOutcome(":test")).red)
    }

    @Test
    fun `a stopped quick run keeps the unrun red classes without an unknown failure`() {
        owe("app.A", "app.B", "app.C")
        val service = service()
        val listener = listener(RunPhase.QUICK, service, stops = true)
        listener.beforeSuite(root)
        listener.afterSuite(descriptor("app.C", root), passed)
        val a = descriptor("app.A", root)
        listener.afterTest(descriptor("app.A", a), failed)
        listener.afterSuite(a, failed)
        listener.afterSuite(descriptor("app.B", root), result(TestResult.ResultType.SKIPPED))
        listener.afterSuite(root, result(TestResult.ResultType.SKIPPED))
        val state = stateOf()
        assertEquals(setOf("app.A", "app.B"), state.red)
        assertFalse(state.unknownFailure)
        assertEquals(1, assertNotNull(service.quickOutcome(":test")).notRun)
    }

    @Test
    fun `a stopped full run keeps the unrun red classes and records no quick count`() {
        owe("app.A", "app.B", "app.C")
        val listener = listener(RunPhase.FULL, stops = true)
        listener.beforeSuite(root)
        listener.afterSuite(descriptor("app.C", root), passed)
        val a = descriptor("app.A", root)
        listener.afterTest(descriptor("app.A", a), failed)
        listener.afterSuite(a, failed)
        listener.afterSuite(descriptor("app.B", root), result(TestResult.ResultType.SKIPPED))
        listener.afterSuite(root, result(TestResult.ResultType.SKIPPED))
        val state = stateOf()
        assertEquals(setOf("app.A", "app.B"), state.red)
        assertEquals(RunPhase.FULL, state.lastPhase)
        assertEquals(null, state.quickNotRun)
        assertFalse("quick-not-run" in Files.readString(temp.resolve("t.state")))
    }

    @Test
    fun `a green nested suite does not clear its outer class`() {
        owe("app.A", "app.B")
        val listener = listener(RunPhase.QUICK, stops = true)
        listener.beforeSuite(root)
        listener.afterSuite(descriptor("app.A\$Inner", root), passed)
        listener.afterTest(descriptor("app.B", root), failed)
        listener.afterSuite(root, failed)
        assertEquals(setOf("app.A", "app.B"), stateOf().red)
    }

    @Test
    fun `a class suite re-typed as skipped stays red`() {
        owe("app.A", "app.B")
        val listener = listener(RunPhase.QUICK, stops = true)
        listener.beforeSuite(root)
        listener.afterSuite(descriptor("app.A", root), result(TestResult.ResultType.SKIPPED))
        listener.afterTest(descriptor("app.B", root), failed)
        listener.afterSuite(root, failed)
        assertEquals(setOf("app.A", "app.B"), stateOf().red)
    }

    @Test
    fun `a green method container does not clear its class when the class suite ends skipped`() {
        owe("app.A", "app.B")
        val service = service()
        val listener = listener(RunPhase.QUICK, service, stops = true)
        listener.beforeSuite(root)
        listener.afterSuite(descriptor("app.A", root, name = "param(int)"), passed)
        listener.afterSuite(descriptor("app.A", root), result(TestResult.ResultType.SKIPPED))
        listener.afterTest(descriptor("app.B", root), failed)
        listener.afterSuite(root, failed)
        assertEquals(setOf("app.A", "app.B"), stateOf().red)
        assertEquals(1, assertNotNull(service.quickOutcome(":test")).notRun)
    }

    @Test
    fun `a stopped full run keeps the unrun red classes red and a full run owed`() {
        owe("app.A", "app.B", "app.C")
        val listener = listener(RunPhase.FULL, stops = true)
        listener.beforeSuite(root)
        listener.afterSuite(descriptor("app.C", root), passed)
        listener.afterTest(descriptor("app.A", root), failed)
        listener.afterSuite(root, failed)
        val state = stateOf()
        assertEquals(setOf("app.A", "app.B"), state.red)
        assertTrue(state.fullRunRequired)
        assertEquals(RunPhase.FULL, state.lastPhase)
    }

    @Test
    fun `without stops a red full run replaces the red set`() {
        owe("app.A", "app.B")
        val listener = listener(RunPhase.FULL)
        listener.beforeSuite(root)
        listener.afterTest(descriptor("app.A", root), failed)
        listener.afterSuite(root, failed)
        assertEquals(setOf("app.A"), stateOf().red)
    }

    @Test
    fun `without stops a red quick run replaces the red set`() {
        owe("app.A", "app.B")
        val service = service()
        val listener = listener(RunPhase.QUICK, service)
        listener.beforeSuite(root)
        listener.afterTest(descriptor("app.B", root), failed)
        listener.afterSuite(root, failed)
        val state = stateOf()
        assertEquals(setOf("app.B"), state.red)
        assertNull(assertNotNull(service.quickOutcome(":test")).notRun)
    }

    @Test
    fun `a stopping run that is green reports no stop`() {
        owe("app.A")
        val service = service()
        val listener = listener(RunPhase.QUICK, service, stops = true)
        listener.beforeSuite(root)
        listener.afterSuite(descriptor("app.A", root), passed)
        listener.afterSuite(root, passed)
        assertEquals(setOf("app.A"), stateOf().red)
        assertNull(assertNotNull(service.quickOutcome(":test")).notRun)
    }

    @Test
    fun `parallel green suites are all remembered`() {
        val red = (0 until 200).map { "app.T$it" }.toTypedArray()
        owe(*red, "app.Bad")
        val service = service()
        val listener = listener(RunPhase.QUICK, service, stops = true)
        listener.beforeSuite(root)
        val pool = Executors.newFixedThreadPool(8)
        try {
            red.map { name -> pool.submit { listener.afterSuite(descriptor(name, root), passed) } }
                .forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        listener.afterTest(descriptor("app.Bad", root), failed)
        listener.afterSuite(root, failed)
        assertEquals(setOf("app.Bad"), stateOf().red)
        assertEquals(0, assertNotNull(service.quickOutcome(":test")).notRun)
    }

    @Test
    fun `parallel failures are all recorded and written once`() {
        val service = service()
        val listener = listener(RunPhase.QUICK, service)
        listener.beforeSuite(root)
        val threads = 8
        val perThread = 1_000
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        try {
            val jobs = (0 until threads).map { t ->
                pool.submit {
                    start.await()
                    for (i in 0 until perThread) listener.afterTest(descriptor("app.T${t}_$i", root), failed)
                }
            }
            start.countDown()
            jobs.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        listener.afterSuite(root, failed)
        assertEquals(threads * perThread, assertNotNull(service.quickOutcome(":test")).failures.size)
        assertEquals(RunResult.RED, stateOf().lastResult)
    }
}
