package gg.aquatic.testimpact.durations

import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestResult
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
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DurationListenerTest {
    @TempDir
    lateinit var temp: Path

    private val warnings = mutableListOf<String>()
    private val file: Path get() = temp.resolve("build/testimpact/durations/test.txt")

    private fun listener() = DurationListener(file, ":test") { warnings.add(it) }

    private fun descriptor(className: String?, parent: TestDescriptor?, name: String? = null): TestDescriptor =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TestDescriptor::class.java)) { _, method, _ ->
            when (method.name) {
                "getClassName" -> className
                "getParent" -> parent
                "getName", "getDisplayName" -> name ?: className ?: "root"
                "toString" -> "descriptor"
                else -> null
            }
        } as TestDescriptor

    private fun result(type: TestResult.ResultType, millis: Long): TestResult =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TestResult::class.java)) { _, method, _ ->
            when (method.name) {
                "getResultType" -> type
                "getStartTime" -> 1_000L
                "getEndTime" -> 1_000L + millis
                "getException" -> null
                else -> null
            }
        } as TestResult

    private val root = descriptor(null, null)
    private val ok = TestResult.ResultType.SUCCESS
    private val bad = TestResult.ResultType.FAILURE

    private fun known(): DurationRead.Known = assertIs<DurationRead.Known>(DurationFile.read(file))

    @Test
    fun `each class is recorded with its duration and result`() {
        val l = listener()
        l.afterSuite(descriptor("app.FastTest", root), result(ok, 12))
        l.afterSuite(descriptor("app.SlowTest", root), result(ok, 600))
        l.afterSuite(descriptor("app.RedTest", root), result(bad, 40))
        l.afterSuite(descriptor("app.SkipTest", root), result(TestResult.ResultType.SKIPPED, 0))
        l.afterSuite(root, result(bad, 700))
        val entries = known().entries
        assertEquals(setOf("app.FastTest", "app.SlowTest", "app.RedTest", "app.SkipTest"), entries.keys)
        assertEquals(12, entries.getValue("app.FastTest").millis)
        assertEquals(600, entries.getValue("app.SlowTest").millis)
        assertEquals(DurationResult.RED, entries.getValue("app.RedTest").result)
        assertEquals(DurationResult.SKIPPED, entries.getValue("app.SkipTest").result)
        assertEquals(DurationResult.GREEN, entries.getValue("app.FastTest").result)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `a nested class folds into its outer class, the longest suite and the worst result win`() {
        val l = listener()
        l.afterSuite(descriptor("app.CalcTest\$Inner", root), result(bad, 30))
        l.afterSuite(descriptor("app.CalcTest", root), result(ok, 100))
        l.afterSuite(root, result(bad, 100))
        val entries = known().entries
        assertEquals(setOf("app.CalcTest"), entries.keys)
        assertEquals(100, entries.getValue("app.CalcTest").millis)
        assertEquals(DurationResult.RED, entries.getValue("app.CalcTest").result)
    }

    @Test
    fun `overlapping executors make the peak the fork count of the run`() {
        val l = listener()
        val first = descriptor(null, root, "Gradle Test Executor 1")
        val second = descriptor(null, root, "Gradle Test Executor 2")
        val third = descriptor(null, root, "Gradle Test Executor 3")
        l.beforeSuite(first)
        l.beforeSuite(second)
        l.beforeSuite(third)
        l.afterSuite(descriptor("app.RedTest", first), result(bad, 40))
        l.afterSuite(first, result(bad, 40))
        l.afterSuite(descriptor("app.OkTest", second), result(ok, 40))
        l.afterSuite(second, result(ok, 40))
        l.afterSuite(third, result(ok, 1))
        l.afterSuite(root, result(bad, 80))
        val entries = known().entries
        assertEquals(3, entries.getValue("app.RedTest").forks)
        assertEquals(1, entries.getValue("app.RedTest").forkedRedRun)
        assertEquals(0, entries.getValue("app.OkTest").forkedRedRun)
    }

    @Test
    fun `executors running one after another peak at one, so a red class is not forked red`() {
        val l = listener()
        for (n in 1..3) {
            val executor = descriptor(null, root, "Gradle Test Executor $n")
            l.beforeSuite(executor)
            if (n == 1) l.afterSuite(descriptor("app.RedTest", executor), result(bad, 40))
            l.afterSuite(executor, result(ok, 1))
        }
        l.afterSuite(root, result(bad, 80))
        val entry = known().entries.getValue("app.RedTest")
        assertEquals(1, entry.forks)
        assertEquals(0, entry.forkedRedRun)
    }

    @Test
    fun `a partial overlap peaks at two`() {
        val l = listener()
        val first = descriptor(null, root, "Gradle Test Executor 1")
        val second = descriptor(null, root, "Gradle Test Executor 2")
        val third = descriptor(null, root, "Gradle Test Executor 3")
        l.beforeSuite(first)
        l.beforeSuite(second)
        l.afterSuite(first, result(ok, 1))
        l.beforeSuite(third)
        l.afterSuite(descriptor("app.RedTest", third), result(bad, 40))
        l.afterSuite(second, result(ok, 1))
        l.afterSuite(third, result(ok, 1))
        l.afterSuite(root, result(bad, 80))
        assertEquals(2, known().entries.getValue("app.RedTest").forks)
    }

    @Test
    fun `one executor is one JVM however many forks are configured, so a red class is not forked red`() {
        val l = listener()
        val only = descriptor(null, root, "Gradle Test Executor 1")
        l.afterSuite(descriptor("app.RedTest", only), result(bad, 40))
        l.afterSuite(only, result(bad, 40))
        l.afterSuite(root, result(bad, 40))
        val entry = known().entries.getValue("app.RedTest")
        assertEquals(1, entry.forks)
        assertEquals(0, entry.forkedRedRun)
        assertEquals(emptyList(), ForkSafety.notForkSafe(known()))
    }

    @Test
    fun `a run that reported no executor records unknown forks`() {
        val l = listener()
        l.afterSuite(descriptor("app.RedTest", root), result(bad, 40))
        l.afterSuite(root, result(bad, 40))
        assertEquals(0, known().entries.getValue("app.RedTest").forks)
    }

    @Test
    fun `a suite without a class name is ignored`() {
        val l = listener()
        l.afterSuite(descriptor(null, root), result(ok, 5))
        l.afterSuite(descriptor("app.ATest", root), result(ok, 5))
        l.afterSuite(root, result(ok, 5))
        assertEquals(setOf("app.ATest"), known().entries.keys)
    }

    @Test
    fun `the file is written once when the root suite ends`() {
        val l = listener()
        l.afterSuite(descriptor("app.ATest", root), result(ok, 5))
        assertFalse(Files.exists(file))
        l.afterSuite(root, result(ok, 5))
        assertEquals(1, known().run)
        l.afterSuite(descriptor("app.LateTest", root), result(ok, 5))
        l.afterSuite(root, result(ok, 5))
        assertEquals(1, known().run)
        assertEquals(setOf("app.ATest"), known().entries.keys)
    }

    @Test
    fun `nothing is written without a root event or without a class`() {
        val l = listener()
        l.afterSuite(descriptor("app.ATest", root), result(ok, 5))
        assertFalse(Files.exists(file))
        listener().afterSuite(root, result(ok, 0))
        assertFalse(Files.exists(file))
    }

    @Test
    fun `classes that finished before a crash are written`() {
        val l = listener()
        l.afterSuite(descriptor("app.DoneTest", root), result(ok, 9))
        l.afterSuite(root, result(bad, 20))
        assertEquals(setOf("app.DoneTest"), known().entries.keys)
    }

    @Test
    fun `a later run keeps classes it did not execute`() {
        val first = listener()
        first.afterSuite(descriptor("app.ATest", root), result(ok, 50))
        first.afterSuite(descriptor("app.BTest", root), result(ok, 60))
        first.afterSuite(root, result(ok, 110))
        val second = listener()
        second.afterSuite(descriptor("app.ATest", root), result(ok, 7))
        second.afterSuite(root, result(ok, 7))
        val after = known()
        assertEquals(2, after.run)
        assertEquals(7, after.entries.getValue("app.ATest").millis)
        assertEquals(60, after.entries.getValue("app.BTest").millis)
        assertEquals(1, after.entries.getValue("app.BTest").run)
    }

    @Test
    fun `a damaged file warns once and is overwritten`() {
        Files.createDirectories(file.parent)
        Files.writeString(file, "garbage\n")
        val l = listener()
        l.afterSuite(descriptor("app.ATest", root), result(ok, 5))
        l.afterSuite(root, result(ok, 5))
        l.afterSuite(root, result(ok, 5))
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains(":test"))
        assertEquals(setOf("app.ATest"), known().entries.keys)
        assertEquals(1, known().run)
    }

    @Test
    fun `a foreign version is ignored with one warning`() {
        Files.createDirectories(file.parent)
        Files.writeString(file, "testimpact-durations 3\nrun=4\na.A\t1\tgreen\t1\n")
        val l = listener()
        l.afterSuite(descriptor("app.ATest", root), result(ok, 5))
        l.afterSuite(root, result(ok, 5))
        assertEquals(1, warnings.size)
        assertEquals(setOf("app.ATest"), known().entries.keys)
    }

    @Test
    fun `an unwritable location warns and does not throw`() {
        Files.writeString(temp.resolve("build"), "a file where a directory should be")
        val l = listener()
        l.afterSuite(descriptor("app.ATest", root), result(ok, 5))
        l.afterSuite(root, result(ok, 5))
        assertEquals(1, warnings.size)
    }

    @Test
    fun `parallel suites are all recorded`() {
        val l = listener()
        val pool = Executors.newFixedThreadPool(8)
        try {
            val done = CountDownLatch(200)
            for (i in 1..200) {
                pool.execute {
                    l.afterSuite(descriptor("app.C$i", root), result(ok, i.toLong()))
                    done.countDown()
                }
            }
            assertTrue(done.await(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
        l.afterSuite(root, result(ok, 1))
        assertEquals(200, known().entries.size)
    }

    @Test
    fun `parallel tasks write their own files`() {
        val one = DurationListener(temp.resolve("one.txt"), ":a") { warnings.add(it) }
        val two = DurationListener(temp.resolve("two.txt"), ":b") { warnings.add(it) }
        one.afterSuite(descriptor("app.OneTest", root), result(ok, 1))
        two.afterSuite(descriptor("app.TwoTest", root), result(ok, 2))
        one.afterSuite(root, result(ok, 1))
        two.afterSuite(root, result(ok, 2))
        assertEquals(setOf("app.OneTest"), assertIs<DurationRead.Known>(DurationFile.read(temp.resolve("one.txt"))).entries.keys)
        assertEquals(setOf("app.TwoTest"), assertIs<DurationRead.Known>(DurationFile.read(temp.resolve("two.txt"))).entries.keys)
    }
}
