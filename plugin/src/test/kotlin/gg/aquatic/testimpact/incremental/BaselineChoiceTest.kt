package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.escalation.state.RedState
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class BaselineChoiceTest {
    private val repo = "a".repeat(64)
    private val merge = "b".repeat(40)
    private val hash = "1".repeat(64)
    private val now = Instant.parse("2026-12-03T12:00:00Z")

    private fun entry(path: String) = SnapshotEntry(ChangeStatus.MODIFIED, path, path, hash, OutputFingerprint.NONE)

    private fun tree(entries: List<SnapshotEntry> = emptyList(), baseCommit: String = "c".repeat(40), edit: (TreeSnapshot) -> TreeSnapshot = { it }) = edit(
        TreeSnapshot(
            pluginVersion = "1.0", task = ":test", writtenAt = "2026-12-02T10:00:00Z", baseRef = "origin/main",
            baseCommit = baseCommit, mergeBase = merge, toolchain = "17", settings = hash, filter = "2".repeat(64),
            selection = hash, entries = entries,
        ),
    )

    private val candidate = SnapshotCandidate(tree(listOf(entry("A.kt"), entry("B.kt")), baseCommit = "d".repeat(40)), Path.of("."))

    private val files = listOf("A.kt", "B.kt").map {
        ChangedFile(ChangeStatus.MODIFIED, FileSnapshot(it, FileKind.SOURCE), FileSnapshot(it, FileKind.SOURCE))
    }

    private val build = "9".repeat(64)

    private fun record(edit: (TreeSnapshot) -> TreeSnapshot = { it }, repoId: String = repo, commit: String = merge, build: String = this.build) =
        BaselineRecord(repoId, build, commit, edit(tree()))

    private fun choose(
        read: BaselineRead,
        repoId: String? = repo,
        red: RedState = RedState.NONE,
        at: Instant = now,
    ): BaselineDecision = BaselineChoice.choose(read, candidate, repoId, build, files, red, at)

    private fun refusal(read: BaselineRead, repoId: String? = repo, red: RedState = RedState.NONE, at: Instant = now): String =
        assertIs<BaselineDecision.Refused>(choose(read, repoId, red, at)).reason

    @Test
    fun `a matching baseline is accepted with the base tip of the candidate`() {
        val accepted = assertIs<BaselineDecision.Accepted>(choose(BaselineRead.Found(record())))
        assertEquals("d".repeat(40), accepted.snapshot.baseCommit)
        assertEquals(BaselineRef(merge, "2026-12-02T10:00:00Z"), accepted.ref)
        assertEquals(emptyList(), accepted.snapshot.entries)
    }

    @Test
    fun `an accepted baseline narrows nothing below the full diff`() {
        val accepted = assertIs<BaselineDecision.Accepted>(choose(BaselineRead.Found(record())))
        val used = assertIs<SnapshotComparison.Used>(SnapshotDelta.compare(accepted.snapshot, candidate.snapshot, files, RedState.NONE))
        assertEquals(files, used.delta)
    }

    @Test
    fun `no store entry or no repository is absent`() {
        assertEquals(BaselineDecision.Absent, choose(BaselineRead.Missing))
        assertEquals(BaselineDecision.Absent, choose(BaselineRead.Found(record()), repoId = null))
    }

    @Test
    fun `a damaged record is refused as corrupt`() {
        assertEquals(BaselineChoice.CORRUPT, refusal(BaselineRead.Corrupt))
    }

    @Test
    fun `another repository, commit or base ref is refused`() {
        assertEquals(BaselineChoice.REPO, refusal(BaselineRead.Found(record(repoId = "f".repeat(64)))))
        assertEquals(BaselineChoice.COMMIT, refusal(BaselineRead.Found(record(commit = "e".repeat(40)))))
        assertEquals(BaselineChoice.BASE_REF, refusal(BaselineRead.Found(record({ it.copy(baseRef = "origin/other") }))))
    }

    @Test
    fun `a baseline of another build of the same repository is refused`() {
        assertEquals(BaselineChoice.BUILD, refusal(BaselineRead.Found(record(build = "8".repeat(64)))))
    }

    @Test
    fun `a baseline with entries is refused`() {
        assertEquals(BaselineChoice.ENTRIES, refusal(BaselineRead.Found(record({ it.copy(entries = listOf(entry("A.kt"))) }))))
    }

    @Test
    fun `a baseline older than 30 days or dated in the future is refused`() {
        val found = BaselineRead.Found(record())
        assertEquals(BaselineChoice.AGE, refusal(found, at = Instant.parse("2026-12-02T10:00:00Z").plus(Duration.ofDays(30)).plusSeconds(1)))
        assertEquals(BaselineChoice.AGE, refusal(found, at = Instant.parse("2026-12-02T09:59:59Z")))
        assertIs<BaselineDecision.Accepted>(choose(found, at = Instant.parse("2026-12-02T10:00:00Z").plus(Duration.ofDays(30))))
    }

    @Test
    fun `a baseline of another plugin, task, toolchain, settings or filter is refused`() {
        assertEquals(SnapshotDelta.PLUGIN_VERSION, refusal(BaselineRead.Found(record({ it.copy(pluginVersion = "0.9") }))))
        assertEquals(SnapshotDelta.TASK, refusal(BaselineRead.Found(record({ it.copy(task = ":other") }))))
        assertEquals(SnapshotDelta.TOOLCHAIN, refusal(BaselineRead.Found(record({ it.copy(toolchain = "21") }))))
        assertEquals(SnapshotDelta.TOOLCHAIN, refusal(BaselineRead.Found(record({ it.copy(toolchain = "") }))))
        assertEquals(SnapshotDelta.SETTINGS, refusal(BaselineRead.Found(record({ it.copy(settings = "3".repeat(64)) }))))
        assertEquals(SnapshotDelta.FILTER, refusal(BaselineRead.Found(record({ it.copy(filter = "3".repeat(64)) }))))
    }

    @Test
    fun `red memory refuses the baseline`() {
        val red = RedState(true, setOf("A"), false, null, null)
        assertEquals(SnapshotDelta.RED_MEMORY, refusal(BaselineRead.Found(record()), red = red))
        assertEquals(SnapshotDelta.RED_MEMORY, refusal(BaselineRead.Found(record()), red = RedState.CORRUPT))
    }

    @Test
    fun `the note names the short commit and the reason`() {
        assertEquals("baseline ${"b".repeat(12)} refused: baseline-age", BaselineChoice.note(merge, BaselineChoice.AGE))
    }
}
