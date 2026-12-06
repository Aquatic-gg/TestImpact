package gg.aquatic.testimpact.fallback

import org.gradle.testfixtures.ProjectBuilder
import org.gradle.tooling.events.FinishEvent
import org.gradle.tooling.events.task.TaskFailureResult
import org.gradle.tooling.events.task.TaskFinishEvent
import org.gradle.tooling.events.task.TaskOperationDescriptor
import org.gradle.tooling.events.task.TaskSuccessResult
import org.junit.jupiter.api.io.TempDir
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class CachedRunRecorderTest {
    @TempDir
    lateinit var tmp: Path

    private val recorder: CachedRunRecorder = ProjectBuilder.builder().build().gradle.sharedServices
        .registerIfAbsent("recorder", CachedRunRecorder::class.java) {}.get()

    private fun file(): Path = tmp.resolve("history/test.properties")

    private inline fun <reified T : Any> fake(crossinline answer: (String) -> Any?): T =
        T::class.java.cast(
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> answer(method.name) },
        )

    private fun success(fromCache: Boolean): TaskSuccessResult =
        fake { name -> if (name == "isFromCache") fromCache else if (name == "isUpToDate") false else null }

    private fun event(path: String, result: Any): FinishEvent {
        val descriptor = fake<TaskOperationDescriptor> { name -> if (name == "getTaskPath") path else null }
        return fake<TaskFinishEvent> { name ->
            when (name) {
                "getDescriptor" -> descriptor
                "getResult" -> result
                else -> null
            }
        }
    }

    @Test
    fun `a planned task restored from the cache writes the marker`() {
        recorder.plan(":test", file(), "17|x|1")
        recorder.onFinish(event(":test", success(fromCache = true)))
        assertEquals(RunRecord("17|x|1"), RunHistory.read(file()))
    }

    @Test
    fun `a planned task restored from the cache keeps the fingerprints of its model`() {
        val classpath = "a".repeat(64)
        val config = "b".repeat(64)
        recorder.plan(":test", file(), "17|x|1", classpath, config)
        recorder.onFinish(event(":test", success(fromCache = true)))
        assertEquals(RunRecord("17|x|1", classpath, config), RunHistory.read(file()))
    }

    @Test
    fun `a task that executed writes nothing`() {
        recorder.plan(":test", file(), null)
        recorder.onFinish(event(":test", success(fromCache = false)))
        assertFalse(Files.exists(file()))
    }

    @Test
    fun `a failed task writes nothing`() {
        recorder.plan(":test", file(), null)
        recorder.onFinish(event(":test", fake<TaskFailureResult> { null }))
        assertFalse(Files.exists(file()))
    }

    @Test
    fun `a task without a plan writes nothing`() {
        recorder.onFinish(event(":test", success(fromCache = true)))
        assertFalse(Files.exists(file()))
    }

    @Test
    fun `two plans for one path write nothing`() {
        recorder.plan(":test", file(), null)
        recorder.plan(":test", tmp.resolve("other.properties"), null)
        recorder.onFinish(event(":test", success(fromCache = true)))
        assertFalse(Files.exists(file()))
        assertFalse(Files.exists(tmp.resolve("other.properties")))
    }

    @Test
    fun `the plan is gone after any event`() {
        recorder.plan(":test", file(), null)
        recorder.onFinish(event(":test", success(fromCache = false)))
        recorder.onFinish(event(":test", success(fromCache = true)))
        assertFalse(Files.exists(file()))
    }

    @Test
    fun `an event of another task keeps the plan`() {
        recorder.plan(":test", file(), null)
        recorder.onFinish(event(":other", success(fromCache = true)))
        assertFalse(Files.exists(file()))
        recorder.onFinish(event(":test", success(fromCache = true)))
        assertTrue(Files.exists(file()))
    }

    @Test
    fun `an event that is not a task finish is ignored`() {
        recorder.plan(":test", file(), null)
        recorder.onFinish(fake<FinishEvent> { null })
        recorder.onFinish(event(":test", success(fromCache = true)))
        assertTrue(Files.exists(file()))
    }
}
