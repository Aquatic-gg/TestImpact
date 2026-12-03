package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.gradle.TaskOutcome
import gg.aquatic.testimpact.incremental.BaselineRef
import gg.aquatic.testimpact.incremental.OutputFingerprint
import gg.aquatic.testimpact.incremental.SnapshotCandidate
import gg.aquatic.testimpact.incremental.SnapshotDelta
import gg.aquatic.testimpact.incremental.SnapshotEntry
import gg.aquatic.testimpact.incremental.TreeSnapshot
import gg.aquatic.testimpact.select.ReachPath
import gg.aquatic.testimpact.select.SeedSet
import gg.aquatic.testimpact.select.SelectReason
import gg.aquatic.testimpact.select.SelectedTest
import gg.aquatic.testimpact.select.Selection
import gg.aquatic.testimpact.select.SelectionUnknownReason
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class IncrementalNarrowingTest {
    private val hash1 = "1".repeat(64)
    private val hash2 = "2".repeat(64)
    private val settings = SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), incremental = true)

    private fun changed(path: String) = ChangedFile(ChangeStatus.MODIFIED, FileSnapshot(path, FileKind.SOURCE), FileSnapshot(path, FileKind.SOURCE))

    private fun entry(path: String, content: String = hash1) = SnapshotEntry(ChangeStatus.MODIFIED, path, path, content, OutputFingerprint.NONE)

    private fun tree(vararg entries: SnapshotEntry) = TreeSnapshot(
        pluginVersion = "1.0", task = ":test", writtenAt = "2026-12-02T10:00:00Z", baseRef = "main", baseCommit = "a",
        mergeBase = "b", toolchain = "17", settings = hash1, filter = hash2, selection = hash1, entries = entries.toList(),
    )

    private fun detection(vararg files: ChangedFile) = ChangeDetection.Known("main", "a", "b", files.toList())

    private fun test(name: String, recognised: Boolean = true) = SelectedTest(
        name, ReachPath("src/A.kt", "A", emptyList(), emptyMap()), SelectReason.REACHED, recognised,
    )

    private fun known(selected: Int, candidates: Int = 20, recognised: Boolean = true, unreadable: List<UnreadableClass> = emptyList()) =
        Selection.Known(":test", List(selected) { test("t.T$it", recognised) }, if (recognised) candidates else 0, candidates, unreadable)

    private val detection = detection(changed("a/A.kt"), changed("b/B.kt"))

    private fun decide(selection: Selection) = SelectionDecision.decide(selection, detection, settings, TestImpactMode.AUTO, false, 1)

    private fun narrow(
        first: Selection,
        stored: Pair<TreeSnapshot, String>?,
        candidate: TreeSnapshot = tree(entry("a/A.kt"), entry("b/B.kt", hash2)),
        red: RedState = RedState.NONE,
        second: Selection = known(1),
    ): IncrementalNarrowing.Narrowed = IncrementalNarrowing.narrow(
        first,
        decide(first),
        SnapshotCandidate(candidate, Path.of(".")),
        detection.files,
        stored,
        red,
        { SeedSet(emptyList()) to second },
        ::decide,
    )

    private val stored = tree(entry("a/A.kt"), entry("b/B.kt")) to "abcdef012345"

    @Test
    fun `no snapshot keeps the first decision and counts the git diff`() {
        val first = known(5)
        val result = narrow(first, null)

        assertEquals(IncrementalOutcome.State.NONE, result.outcome.state)
        assertEquals(5, result.outcome.gitDiffSelected)
        assertEquals(TaskOutcome.SELECTED, result.decision.outcome)
        assertEquals(5, result.decision.selected.size)
        assertNull(result.selection)
    }

    @Test
    fun `a usable snapshot narrows the selection to the files that differ`() {
        val result = narrow(known(5), stored, second = known(1))

        assertEquals(IncrementalOutcome.State.USED, result.outcome.state)
        assertEquals(listOf("b/B.kt"), result.outcome.delta)
        assertEquals("abcdef012345", result.outcome.snapshotId)
        assertEquals(5, result.outcome.gitDiffSelected)
        assertEquals(listOf("t.T0"), result.decision.selected.map { it.className })
        assertEquals(listOf("a/A.kt", "b/B.kt"), result.decision.changedFiles)
        assertEquals(1, (result.selection as Selection.Known).tests.size)
    }

    @Test
    fun `a baseline narrows to the full diff and is named in the outcome`() {
        val ref = BaselineRef("b".repeat(40), "2026-12-02T10:00:00Z")
        val first = known(5)
        var selections = 0
        val result = IncrementalNarrowing.narrow(
            first,
            decide(first),
            SnapshotCandidate(tree(entry("a/A.kt"), entry("b/B.kt", hash2)), Path.of(".")),
            detection.files,
            tree() to "bbbbbbbbbbbb",
            RedState.NONE,
            { selections++; SeedSet(emptyList()) to known(3) },
            ::decide,
            ref,
        )

        assertEquals(0, selections, "the delta is the full diff, so the first selection stands")
        assertEquals(5, result.decision.selected.size)
        assertEquals(IncrementalOutcome.State.USED, result.outcome.state)
        assertEquals(listOf("a/A.kt", "b/B.kt"), result.outcome.delta)
        assertEquals(ref, result.outcome.baseline)
        assertTrue(result.outcome.describe(2).startsWith("compared with baseline ${"b".repeat(40)} of 2026-12-02T10:00:00Z: 2 of 2"))
    }

    @Test
    fun `a snapshot of this checkout names no baseline`() {
        val result = narrow(known(5), stored, second = known(1))
        assertNull(result.outcome.baseline)
        assertTrue(result.outcome.describe(2).startsWith("compared with snapshot abcdef012345"))
    }

    @Test
    fun `an unchanged tree selects nothing`() {
        val result = narrow(known(5), stored, candidate = tree(entry("a/A.kt"), entry("b/B.kt")), second = known(0))

        assertEquals(IncrementalOutcome.State.USED, result.outcome.state)
        assertEquals(TaskOutcome.EMPTY, result.decision.outcome)
    }

    @Test
    fun `wide-change is judged on the narrowed selection`() {
        val wide = known(15)
        assertEquals(FullRunRule.WIDE_CHANGE.id, decide(wide).fullRule)

        val result = narrow(wide, stored, second = known(2))

        assertEquals(IncrementalOutcome.State.USED, result.outcome.state)
        assertEquals(TaskOutcome.SELECTED, result.decision.outcome)
        assertEquals(15, result.outcome.gitDiffSelected)
    }

    @Test
    fun `a narrowed selection that is still wide stays full`() {
        val result = narrow(known(15), stored, second = known(14))

        assertEquals(IncrementalOutcome.State.USED, result.outcome.state)
        assertEquals(FullRunRule.WIDE_CHANGE.id, result.decision.fullRule)
    }

    @Test
    fun `a first decision of another full rule is kept`() {
        val first = known(3, recognised = false)
        val result = narrow(first, stored)

        assertEquals(IncrementalOutcome.State.IGNORED, result.outcome.state)
        assertEquals(FullRunRule.NOT_RECOGNISED.id, result.outcome.reason)
        assertEquals(FullRunRule.NOT_RECOGNISED.id, result.decision.fullRule)
    }

    @Test
    fun `an unknown first selection is kept`() {
        val first = Selection.Unknown(":test", SelectionUnknownReason.GRAPH_UNKNOWN, "no graph")
        val result = narrow(first, stored)

        assertEquals(IncrementalOutcome.State.IGNORED, result.outcome.state)
        assertEquals(IncrementalOutcome.SELECTION_UNKNOWN, result.outcome.reason)
        assertNull(result.outcome.gitDiffSelected)
        assertEquals(TaskOutcome.FULL, result.decision.outcome)
    }

    @Test
    fun `unreadable class files in either selection skip the narrowing`() {
        val unreadable = listOf(UnreadableClass("t.Broken", "x.class", "bad"))

        val inFirst = narrow(known(2, unreadable = unreadable), stored)
        assertEquals(IncrementalOutcome.UNREADABLE, inFirst.outcome.reason)
        assertNull(inFirst.selection)

        val first = known(5)
        val inSecond = narrow(first, stored, second = known(1, unreadable = unreadable))
        assertEquals(IncrementalOutcome.State.IGNORED, inSecond.outcome.state)
        assertEquals(IncrementalOutcome.UNREADABLE, inSecond.outcome.reason)
        assertEquals(5, inSecond.decision.selected.size)
    }

    @Test
    fun `an unknown narrowed selection keeps the first decision`() {
        val second = Selection.Unknown(":test", SelectionUnknownReason.CHANGE_NOT_MAPPED, "odd")
        val result = narrow(known(5), stored, second = second)

        assertEquals(IncrementalOutcome.SELECTION_UNKNOWN, result.outcome.reason)
        assertEquals(5, result.decision.selected.size)
    }

    @Test
    fun `a refused snapshot is reported with its reason and the first decision stays`() {
        val other = tree(entry("a/A.kt"), entry("b/B.kt")).copy(toolchain = "21") to "id1"
        val result = narrow(known(5), other)

        assertEquals(IncrementalOutcome.State.IGNORED, result.outcome.state)
        assertEquals(SnapshotDelta.TOOLCHAIN, result.outcome.reason)
        assertEquals("id1", result.outcome.snapshotId)
        assertEquals(5, result.decision.selected.size)
    }

    @Test
    fun `owed red memory refuses the snapshot`() {
        val result = narrow(known(5), stored, red = RedState.CORRUPT)

        assertEquals(SnapshotDelta.RED_MEMORY, result.outcome.reason)
    }

    @Test
    fun `the console text names the snapshot and the git diff count`() {
        val used = narrow(known(5), stored).outcome
        assertEquals(
            "compared with snapshot abcdef012345 of 2026-12-02T10:00:00Z: 1 of 2 changed files differ, the git diff would select 5",
            used.describe(2),
        )
        assertEquals("no snapshot, measured from the git base", narrow(known(5), null).outcome.describe(2))
        val ignored = narrow(known(5), stored, red = RedState.CORRUPT).outcome
        assertEquals("snapshot abcdef012345 not used (red-memory), measured from the git base", ignored.describe(2))
    }

    @Test
    fun `an unused snapshot returns the very decision it was given`() {
        val first = known(5)
        val firstDecision = decide(first)
        val result = IncrementalNarrowing.narrow(
            first, firstDecision, SnapshotCandidate(tree(entry("a/A.kt"), entry("b/B.kt")), Path.of(".")), detection.files, null,
            RedState.NONE, { error("no snapshot, no second selection") }, ::decide,
        )

        assertSame(firstDecision, result.decision)
        assertTrue(result.seeds == null)
    }
}
