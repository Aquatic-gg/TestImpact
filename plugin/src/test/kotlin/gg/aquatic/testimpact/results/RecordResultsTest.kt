package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RedStateFile
import gg.aquatic.testimpact.escalation.state.RunPhase
import gg.aquatic.testimpact.escalation.state.RunResult
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.TestImpactPlugin
import gg.aquatic.testimpact.gradle.internal.FilterFingerprint
import gg.aquatic.testimpact.gradle.internal.ServiceNames
import gg.aquatic.testimpact.incremental.TestEvents
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.TestResult.ResultType
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RecordResultsTest {
    @TempDir
    lateinit var temp: Path

    private val repo = "c".repeat(64)
    private val key = "aa" + "1".repeat(62)
    private val project by lazy { ProjectBuilder.builder().withProjectDir(temp.resolve("p").also(Files::createDirectories).toFile()).build() }

    private val inputs: Provider<SelectionInputsService> by lazy {
        project.plugins.apply(TestImpactPlugin::class.java)
        @Suppress("UNCHECKED_CAST")
        project.gradle.sharedServices.registrations.getByName(ServiceNames.selectionInputs).service as Provider<SelectionInputsService>
    }

    private val statePath: Path get() = temp.resolve("state").resolve("test.state")
    private val store by lazy { ResultStore(temp.resolve("store"), repo, "run-1", Instant::now) }

    private fun testTask(): Test = project.tasks.findByName("test") as? Test ?: project.tasks.register("test", Test::class.java).get()

    private fun action() = RecordResults(inputs, statePath.toFile(), ":test")

    private fun watch(
        applied: Boolean = true,
        type: ResultType = ResultType.SUCCESS,
        filter: String = FilterFingerprint.of(testTask()),
        offer: Boolean = true,
    ) {
        val root = TestEvents.descriptor()
        val listener = ClassOutcomeListener(store, ":test", applied, if (offer) ResultOffer(filter, mapOf("a.ATest" to key), 0) else null)
        listener.beforeSuite(root)
        listener.afterTest(TestEvents.descriptor(root, "a.ATest"), TestEvents.result(type, 1))
        listener.afterSuite(root, TestEvents.result(if (type == ResultType.FAILURE) ResultType.FAILURE else ResultType.SUCCESS))
        inputs.get().watchResults(":test", listener)
    }

    private fun record(): Int = action().record(testTask(), inputs.get())

    @kotlin.test.Test
    fun `a run watched under another build key is not read`() {
        watch()

        assertEquals(0, RecordResults(inputs, statePath.toFile(), ":incl:test").record(testTask(), inputs.get()))
    }

    @kotlin.test.Test
    fun `a green run records the passed class once`() {
        watch()

        assertEquals(1, record())
        assertEquals(1, assertNotNull(store.green(key)).runs)
        assertEquals(1, record())
        assertEquals(1, assertNotNull(store.green(key)).runs, "a second recording of the same build does not raise the count")
    }

    @kotlin.test.Test
    fun `a run that was not watched records nothing`() {
        assertEquals(0, record())
        assertNull(store.green(key))
    }

    @kotlin.test.Test
    fun `a run without an offer records nothing`() {
        watch(offer = false)

        assertEquals(0, record())
    }

    @kotlin.test.Test
    fun `a selection that did not apply records nothing`() {
        watch(applied = false)

        assertEquals(0, record())
        assertNull(store.green(key))
    }

    @kotlin.test.Test
    fun `a red run records nothing`() {
        watch(type = ResultType.FAILURE)

        assertEquals(0, record())
        assertNull(store.green(key))
    }

    @kotlin.test.Test
    fun `a changed filter records nothing`() {
        watch(filter = "another filter")

        assertEquals(0, record())
        assertNull(store.green(key))
    }

    @kotlin.test.Test
    fun `an owed full run records nothing`() {
        watch()
        Files.createDirectories(statePath.parent)
        Files.writeString(statePath, RedStateFile.render(RedState(true, setOf("a.ATest"), false, RunPhase.QUICK, RunResult.RED)))

        assertEquals(0, record())
        assertNull(store.green(key))
    }
}
