package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.gradle.SelectionInputsService
import gg.aquatic.testimpact.gradle.TestImpactPlugin
import gg.aquatic.testimpact.gradle.internal.FilterFingerprint
import gg.aquatic.testimpact.gradle.internal.ServiceNames
import gg.aquatic.testimpact.results.ResultOffer
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.TestResult
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RecordSnapshotTest {
    @TempDir
    lateinit var temp: Path

    private val project by lazy { ProjectBuilder.builder().withProjectDir(temp.resolve("p").also(Files::createDirectories).toFile()).build() }

    private val inputs: Provider<SelectionInputsService> by lazy {
        project.plugins.apply(TestImpactPlugin::class.java)
        @Suppress("UNCHECKED_CAST")
        project.gradle.sharedServices.registrations.getByName(ServiceNames.selectionInputs).service as Provider<SelectionInputsService>
    }

    private val snapshotPath: Path get() = temp.resolve("out").resolve("test.snapshot")
    private val statePath: Path get() = temp.resolve("state").resolve("test.state")
    private val selectionPath: Path get() = temp.resolve("selection")
    private val tree: Path get() = temp.resolve("tree")

    private fun testTask(): Test = project.tasks.findByName("test") as? Test ?: project.tasks.register("test", Test::class.java).get()

    private fun action() = RecordSnapshot(
        project.provider { project.layout.projectDirectory.file(selectionPath.toString()) },
        inputs,
        snapshotPath.toFile(),
        statePath.toFile(),
    )

    private fun green(applied: Boolean = true, task: String = ":test"): GreenRunListener {
        val listener = GreenRunListener(applied, task)
        val root = TestEvents.descriptor()
        listener.beforeSuite(root)
        listener.afterSuite(root, TestEvents.result(TestResult.ResultType.SUCCESS))
        return listener
    }

    /** Sets up a consistent, promotable run and returns the candidate's tree file. */
    private fun arrange(
        listener: GreenRunListener = green(),
        selection: String = "testimpact-selection 1\nselected\na.A\n",
        directory: Boolean = false,
    ) {
        Files.createDirectories(tree)
        if (directory) Files.createDirectories(tree.resolve("a.txt")) else Files.writeString(tree.resolve("a.txt"), "one")
        Files.writeString(selectionPath, selection)
        val content = ContentHash(tree).of("a.txt")
        val snapshot = TreeSnapshot(
            pluginVersion = "1.0", task = ":test", writtenAt = "", baseRef = "main", baseCommit = "c".repeat(40), mergeBase = "d".repeat(40),
            toolchain = "17", settings = "e".repeat(64), filter = FilterFingerprint.of(testTask()), selection = "",
            entries = listOf(SnapshotEntry(ChangeStatus.UNTRACKED, null, "a.txt", content, OutputFingerprint.NONE)),
        )
        val service = inputs.get()
        service.watch(snapshotPath, listener)
        service.offerCandidate(snapshotPath, SnapshotCandidate(snapshot, tree).withSelection(ContentHash.sha256(Files.readAllBytes(selectionPath))))
    }

    private fun promote(): String? = action().promote(testTask(), Instant.parse("2026-12-02T10:00:00Z"))

    @kotlin.test.Test
    fun `every guard holding writes a readable snapshot`() {
        arrange()

        assertNull(promote())
        val written = assertNotNull(SnapshotFile.read(snapshotPath))
        assertEquals("2026-12-02T10:00:00Z", written.writtenAt)
        assertEquals(listOf("a.txt"), written.entries.map { it.newPath })
    }

    @kotlin.test.Test
    fun `a run that reused classes from the result cache writes nothing`() {
        arrange()
        inputs.get().offerResults(":test", ResultOffer("", mapOf("a.ATest" to "a".repeat(64)), 1))

        assertEquals("classes were reused from the result cache", promote())
        assertNull(SnapshotFile.read(snapshotPath))
    }

    @kotlin.test.Test
    fun `an offer that reused nothing does not hold the snapshot back`() {
        arrange()
        inputs.get().offerResults(":test", ResultOffer("", emptyMap(), 0))

        assertNull(promote())
    }

    @kotlin.test.Test
    fun `a tree measured for another task under the same file writes nothing`() {
        arrange()
        val service = inputs.get()
        val candidate = assertNotNull(service.candidate(snapshotPath))
        service.offerCandidate(snapshotPath, candidate.copy(snapshot = candidate.snapshot.copy(task = ":other:test")))

        assertEquals("the tree under this snapshot file was measured for another task", promote())
        assertFalse(Files.exists(snapshotPath))
    }

    @kotlin.test.Test
    fun `a run watched for another task under the same file writes nothing`() {
        arrange(green(task = ":other:test"))

        assertEquals("the run watched under this snapshot file belongs to another task", promote())
        assertFalse(Files.exists(snapshotPath))
    }

    @kotlin.test.Test
    fun `an unwatched run writes nothing`() {
        assertEquals("the run was not watched", promote())
        assertFalse(Files.exists(snapshotPath))
    }

    @kotlin.test.Test
    fun `a selection that did not apply writes nothing`() {
        arrange(green(applied = false))

        assertEquals("the selection did not apply to the task", promote())
        assertFalse(Files.exists(snapshotPath))
    }

    @kotlin.test.Test
    fun `a missing candidate writes nothing`() {
        arrange()
        inputs.get().offerCandidate(snapshotPath, null)

        assertEquals("the selection measured no tree", promote())
    }

    @kotlin.test.Test
    fun `a selection file replaced after the tree was measured writes nothing`() {
        arrange()
        Files.writeString(selectionPath, "testimpact-selection 1\nfull\n")

        assertEquals("the selection file is not the one the tree was measured for", promote())
        assertFalse(Files.exists(snapshotPath))
    }

    @kotlin.test.Test
    fun `a run that was not green writes nothing`() {
        arrange(GreenRunListener(true, ":test"))

        assertEquals("the run was not green end to end", promote())
        assertFalse(Files.exists(snapshotPath))
    }

    @kotlin.test.Test
    fun `owed red memory writes nothing`() {
        arrange()
        Files.createDirectories(statePath.parent)
        Files.writeString(statePath, "garbage")

        assertEquals("a green run of every class is still owed", promote())
        assertFalse(Files.exists(snapshotPath))
    }

    @kotlin.test.Test
    fun `a changed filter writes nothing`() {
        arrange()
        testTask().systemProperty("flavour", "other")

        assertEquals("the test filter changed", promote())
        assertFalse(Files.exists(snapshotPath))
    }

    @kotlin.test.Test
    fun `a file edited during the run writes nothing`() {
        arrange()
        Files.writeString(tree.resolve("a.txt"), "two")

        assertEquals("a changed file was edited during the run", promote())
        assertFalse(Files.exists(snapshotPath))
    }

    @kotlin.test.Test
    fun `a changed file that cannot be hashed is still recorded and never matches`() {
        arrange(directory = true)

        assertNull(promote())
        val written = assertNotNull(SnapshotFile.read(snapshotPath))
        assertEquals(listOf(ContentHash.OPAQUE), written.entries.map { it.content })
    }

    @kotlin.test.Test
    fun `execute never throws when the selection file is missing`() {
        arrange()
        Files.delete(selectionPath)

        action().execute(testTask())

        assertFalse(Files.exists(snapshotPath))
    }
}
