package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SnapshotCandidatesTest {
    private fun file(status: ChangeStatus, old: String?, new: String?) = ChangedFile(
        status, old?.let { FileSnapshot(it, FileKind.SOURCE) }, new?.let { FileSnapshot(it, FileKind.SOURCE) },
    )

    private fun build(vararg files: ChangedFile, baseRef: String = "main") = SnapshotCandidates.build(
        ":test",
        ChangeDetection.Known(baseRef, "c1", "m1", files.toList()),
        "1.0",
        "17",
        "s".repeat(64),
        "f".repeat(64),
        { path -> "content:$path" },
        { changed -> "output:${changed.path}" },
    )

    @Test
    fun `one entry per changed file in the order of the diff`() {
        val snapshot = assertNotNull(
            build(file(ChangeStatus.MODIFIED, "A.kt", "A.kt"), file(ChangeStatus.RENAMED, "Old.kt", "New.kt"), file(ChangeStatus.UNTRACKED, null, "U.kt")),
        )

        assertEquals(
            listOf(
                SnapshotEntry(ChangeStatus.MODIFIED, "A.kt", "A.kt", "content:A.kt", "output:A.kt"),
                SnapshotEntry(ChangeStatus.RENAMED, "Old.kt", "New.kt", "content:New.kt", "output:New.kt"),
                SnapshotEntry(ChangeStatus.UNTRACKED, null, "U.kt", "content:U.kt", "output:U.kt"),
            ),
            snapshot.entries,
        )
        assertEquals("", snapshot.selection)
        assertEquals("main", snapshot.baseRef)
        assertEquals("c1", snapshot.baseCommit)
        assertEquals("m1", snapshot.mergeBase)
        assertEquals("17", snapshot.toolchain)
        assertEquals(":test", snapshot.task)
    }

    @Test
    fun `a deleted file is hashed under its old path`() {
        val snapshot = assertNotNull(build(file(ChangeStatus.DELETED, "Gone.kt", null)))

        assertEquals("content:Gone.kt", snapshot.entries.single().content)
    }

    @Test
    fun `a path with a control character gives no candidate`() {
        assertNull(build(file(ChangeStatus.UNTRACKED, null, "a\tb.kt")))
        assertNull(build(file(ChangeStatus.UNTRACKED, null, "a\nb.kt")))
        assertNull(build(file(ChangeStatus.MODIFIED, "A.kt", "A.kt"), baseRef = "ma\nin"))
    }

    @Test
    fun `more files than the snapshot file holds give no candidate`() {
        val files = List(SnapshotFile.MAX_ENTRIES + 1) { file(ChangeStatus.UNTRACKED, null, "f$it.kt") }

        assertNull(build(*files.toTypedArray()))
    }

    @Test
    fun `the candidate with its selection is a snapshot the file format accepts`() {
        val snapshot = assertNotNull(build(file(ChangeStatus.MODIFIED, "A.kt", "A.kt")))
        val withSelection = SnapshotCandidate(snapshot, java.nio.file.Path.of(".")).withSelection("a".repeat(64))

        assertEquals("a".repeat(64), withSelection.snapshot.selection)
        assertEquals("", snapshot.selection)
    }
}
