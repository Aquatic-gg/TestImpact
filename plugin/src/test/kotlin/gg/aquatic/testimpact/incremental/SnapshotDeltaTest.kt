package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.fallback.FallbackCapture
import gg.aquatic.testimpact.escalation.state.RunPhase
import gg.aquatic.testimpact.escalation.state.RunResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SnapshotDeltaTest {
    private val hash1 = "1".repeat(64)
    private val hash2 = "2".repeat(64)

    private fun changed(path: String, status: ChangeStatus = ChangeStatus.MODIFIED) =
        ChangedFile(status, FileSnapshot(path, FileKind.SOURCE), FileSnapshot(path, FileKind.SOURCE))

    private fun entry(
        path: String,
        content: String = hash1,
        output: String = OutputFingerprint.NONE,
        status: ChangeStatus = ChangeStatus.MODIFIED,
    ) = SnapshotEntry(status, path, path, content, output)

    private fun tree(vararg entries: SnapshotEntry, edit: (TreeSnapshot) -> TreeSnapshot = { it }) = edit(
        TreeSnapshot(
            pluginVersion = "1.0", task = ":test", writtenAt = "2026-12-02T10:00:00Z", baseRef = "origin/main",
            baseCommit = "c1", mergeBase = "m1", toolchain = "17", settings = hash1, filter = hash2, selection = hash1,
            entries = entries.toList(),
        ),
    )

    private fun compare(
        snapshot: TreeSnapshot,
        candidate: TreeSnapshot,
        red: RedState = RedState.NONE,
    ): SnapshotComparison =
        SnapshotDelta.compare(snapshot, candidate, candidate.entries.map { changed(it.newPath ?: it.oldPath.orEmpty()) }, red)

    private fun delta(result: SnapshotComparison): List<String> =
        (result as SnapshotComparison.Used).delta.map { it.path }

    @Test
    fun `an unchanged file is not in the delta`() {
        val result = compare(tree(entry("A.kt"), entry("B.kt")), tree(entry("A.kt"), entry("B.kt")))

        assertEquals(emptyList(), delta(result))
    }

    @Test
    fun `a changed content, output, status or a new path is in the delta`() {
        val snapshot = tree(entry("A.kt"), entry("B.kt"), entry("C.kt"), entry("D.kt"))
        val candidate = tree(
            entry("A.kt", content = hash2),
            entry("B.kt", output = hash2),
            entry("C.kt", status = ChangeStatus.ADDED),
            entry("D.kt"),
            entry("New.kt"),
        )

        assertEquals(listOf("A.kt", "B.kt", "C.kt", "New.kt"), delta(compare(snapshot, candidate)))
    }

    @Test
    fun `a rename pair is compared as a pair`() {
        val rename = SnapshotEntry(ChangeStatus.RENAMED, "Old.kt", "New.kt", hash1, OutputFingerprint.NONE)
        val edited = rename.copy(content = hash2)
        val files = listOf(
            ChangedFile(ChangeStatus.RENAMED, FileSnapshot("Old.kt", FileKind.SOURCE), FileSnapshot("New.kt", FileKind.SOURCE)),
        )

        assertEquals(listOf("New.kt"), delta(SnapshotDelta.compare(tree(rename), tree(edited), files, RedState.NONE)))
        assertEquals(emptyList(), delta(SnapshotDelta.compare(tree(rename), tree(rename), files, RedState.NONE)))
        assertEquals(SnapshotComparison.Ignored(SnapshotDelta.LEFT_DIFF), compare(tree(rename), tree(entry("New.kt"))))
        assertEquals(
            SnapshotComparison.Ignored(SnapshotDelta.LEFT_DIFF),
            compare(tree(rename), tree(rename.copy(newPath = "Other.kt"))),
        )
    }

    @Test
    fun `an opaque content or output is never equal`() {
        val opaque = entry("A.kt", content = ContentHash.OPAQUE)
        val opaqueOutput = entry("B.kt", output = OutputFingerprint.OPAQUE)

        val result = compare(tree(opaque, opaqueOutput), tree(opaque, opaqueOutput))

        assertEquals(listOf("A.kt", "B.kt"), delta(result))
    }

    @Test
    fun `a deleted file that is still deleted is not in the delta`() {
        val gone = SnapshotEntry(ChangeStatus.DELETED, "Gone.kt", null, ContentHash.ABSENT, OutputFingerprint.NONE)
        val files = listOf(ChangedFile(ChangeStatus.DELETED, FileSnapshot("Gone.kt", FileKind.SOURCE), null))

        val result = SnapshotDelta.compare(tree(gone), tree(gone), files, RedState.NONE)

        assertEquals(emptyList(), delta(result))
    }

    @Test
    fun `a file that left the diff makes the snapshot unusable`() {
        val result = compare(tree(entry("A.kt"), entry("B.kt")), tree(entry("A.kt")))

        assertEquals(SnapshotComparison.Ignored("left-diff"), result)
    }

    @Test
    fun `each header difference has its own reason`() {
        val snapshot = tree(entry("A.kt"))
        val cases = mapOf<String, (TreeSnapshot) -> TreeSnapshot>(
            "plugin-version" to { it.copy(pluginVersion = "2.0") },
            "task" to { it.copy(task = ":other") },
            "base" to { it.copy(baseRef = "origin/dev") },
            "toolchain" to { it.copy(toolchain = "21") },
            "settings" to { it.copy(settings = hash2) },
            "filter" to { it.copy(filter = hash1) },
        )

        for ((reason, change) in cases) {
            assertEquals(SnapshotComparison.Ignored(reason), compare(snapshot, change(snapshot)), reason)
        }
        assertEquals(SnapshotComparison.Ignored("base"), compare(snapshot, snapshot.copy(baseCommit = "c2")))
        assertEquals(SnapshotComparison.Ignored("base"), compare(snapshot, snapshot.copy(mergeBase = "m2")))
    }

    @Test
    fun `tasks whose names share a file name never use each other's snapshot`() {
        assertEquals(FallbackCapture.fileName("it test"), FallbackCapture.fileName("it_test"))
        val snapshot = tree(entry("A.kt")) { it.copy(task = ":it test") }

        assertEquals(
            SnapshotComparison.Ignored("task"),
            compare(snapshot, snapshot.copy(task = ":it_test")),
        )
    }

    @Test
    fun `the written time and the selection hash do not matter`() {
        val snapshot = tree(entry("A.kt"))

        val result = compare(snapshot, snapshot.copy(writtenAt = "2027-01-01T00:00:00Z", selection = hash2))

        assertEquals(emptyList(), delta(result))
    }

    @Test
    fun `an owed red memory makes the snapshot unusable`() {
        val snapshot = tree(entry("A.kt"))
        val owed = RedState(true, setOf("ATest"), false, RunPhase.FULL, RunResult.RED)
        val unknown = RedState(false, emptySet(), true, RunPhase.FULL, RunResult.RED)
        val green = RedState(false, emptySet(), false, RunPhase.FULL, RunResult.GREEN)

        assertEquals(SnapshotComparison.Ignored("red-memory"), compare(snapshot, snapshot, owed))
        assertEquals(SnapshotComparison.Ignored("red-memory"), compare(snapshot, snapshot, unknown))
        assertEquals(SnapshotComparison.Ignored("red-memory"), compare(snapshot, snapshot, RedState.CORRUPT))
        assertEquals(emptyList(), delta(compare(snapshot, snapshot, green)))
    }

    @Test
    fun `an empty snapshot against a bigger diff selects everything of it`() {
        val result = compare(tree(), tree(entry("A.kt"), entry("B.kt")))

        assertEquals(listOf("A.kt", "B.kt"), delta(result))
    }

    @Test
    fun `entries and files must line up`() {
        assertFailsWith<IllegalArgumentException> {
            SnapshotDelta.compare(tree(), tree(entry("A.kt")), emptyList(), RedState.NONE)
        }
    }
}
