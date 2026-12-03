package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.incremental.TestEvents
import org.gradle.api.tasks.testing.TestResult.ResultType
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClassOutcomeListenerTest {
    @TempDir
    lateinit var tmp: Path

    private val repo = "c".repeat(64)
    private val keyA = "aa" + "1".repeat(62)
    private val keyB = "bb" + "2".repeat(62)
    private val root = TestEvents.descriptor()

    private fun store() = ResultStore(tmp.resolve("store"), repo, "run-1", Instant::now)

    private fun listener(offer: ResultOffer? = ResultOffer("f", mapOf("a.ATest" to keyA, "b.BTest" to keyB), 0)) =
        ClassOutcomeListener(store(), ":test", true, offer)

    private fun finish(listener: ClassOutcomeListener) {
        listener.beforeSuite(root)
        listener.afterSuite(root, TestEvents.result(ResultType.SUCCESS))
    }

    private fun test(listener: ClassOutcomeListener, className: String?, type: ResultType) =
        listener.afterTest(TestEvents.descriptor(root, className), TestEvents.result(type, 1))

    @Test
    fun `a class that passed a test and failed none is green`() {
        val listener = listener()

        test(listener, "a.ATest", ResultType.SUCCESS)
        test(listener, "a.ATest", ResultType.SUCCESS)
        finish(listener)

        assertEquals(mapOf("a.ATest" to keyA), listener.greenKeys())
        assertTrue(listener.sawGreenRun)
    }

    @Test
    fun `a nested class counts for its top-level class`() {
        val listener = listener()

        test(listener, "a.ATest\$Inner", ResultType.SUCCESS)

        assertEquals(mapOf("a.ATest" to keyA), listener.greenKeys())
    }

    @Test
    fun `a failure writes the red mark at once and keeps the class out of the green set`() {
        val store = store()
        val listener = ClassOutcomeListener(store, ":test", true, ResultOffer("f", mapOf("a.ATest" to keyA, "b.BTest" to keyB), 0))

        test(listener, "a.ATest", ResultType.SUCCESS)
        test(listener, "a.ATest\$Inner", ResultType.FAILURE)
        test(listener, "b.BTest", ResultType.SUCCESS)

        assertTrue(store.isRed("a.ATest"))
        assertFalse(store.isRed("b.BTest"))
        assertEquals(mapOf("b.BTest" to keyB), listener.greenKeys())
    }

    @Test
    fun `a failed class suite is a failure of the class`() {
        val store = store()
        val listener = ClassOutcomeListener(store, ":test", true, ResultOffer("f", mapOf("a.ATest" to keyA), 0))
        val suite = TestEvents.descriptor(root, "a.ATest")

        test(listener, "a.ATest", ResultType.SUCCESS)
        listener.afterSuite(suite, TestEvents.result(ResultType.FAILURE))

        assertTrue(store.isRed("a.ATest"))
        assertTrue(listener.greenKeys().isEmpty())
    }

    @Test
    fun `skipped tests and tests without a class make nothing green`() {
        val listener = listener()

        test(listener, "a.ATest", ResultType.SKIPPED)
        test(listener, null, ResultType.SUCCESS)

        assertTrue(listener.greenKeys().isEmpty())
    }

    @Test
    fun `a class without an offered key is never green but still gets a red mark`() {
        val store = store()
        val listener = ClassOutcomeListener(store, ":test", true, ResultOffer("f", mapOf("a.ATest" to keyA), 0))

        test(listener, "z.ZTest", ResultType.SUCCESS)
        test(listener, "z.ZTest", ResultType.FAILURE)

        assertTrue(listener.greenKeys().isEmpty())
        assertTrue(store.isRed("z.ZTest"))
    }

    @Test
    fun `without an offer only red marks are written`() {
        val store = store()
        val listener = ClassOutcomeListener(store, ":test", true, null)

        test(listener, "a.ATest", ResultType.SUCCESS)
        test(listener, "b.BTest", ResultType.FAILURE)

        assertTrue(listener.greenKeys().isEmpty())
        assertTrue(store.isRed("b.BTest"))
    }

    @Test
    fun `callbacks from several threads all count`() {
        val names = (1..64).associate { "p.T$it" to "%02x".format(it) + "0".repeat(62) }
        val listener = listener(ResultOffer("f", names, 0))
        val pool = Executors.newFixedThreadPool(8)
        val done = CountDownLatch(names.size)
        for (name in names.keys) {
            pool.execute {
                test(listener, name, ResultType.SUCCESS)
                done.countDown()
            }
        }

        assertTrue(done.await(10, TimeUnit.SECONDS))
        pool.shutdown()
        assertEquals(names, listener.greenKeys())
    }
}
