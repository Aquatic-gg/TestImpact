package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BaselineFileTest {
    private val repo = "a".repeat(64)
    private val build = "f".repeat(64)
    private val commit = "d".repeat(40)

    private fun snapshot(entries: List<SnapshotEntry> = emptyList(), mergeBase: String = commit) = TreeSnapshot(
        pluginVersion = "1.2.3", task = ":test", writtenAt = "2026-12-02T10:15:30Z", baseRef = "origin/main",
        baseCommit = "c".repeat(40), mergeBase = mergeBase, toolchain = "17|vendor", settings = "a".repeat(64),
        filter = "b".repeat(64), selection = "e".repeat(64), entries = entries,
    )

    private fun record(snapshot: TreeSnapshot = snapshot()) = BaselineRecord(repo, build, snapshot.mergeBase, snapshot)

    private fun text(record: BaselineRecord = record()): String = String(assertNotNull(BaselineFile.encode(record)))

    private fun decode(text: String): BaselineRecord? = BaselineFile.decode(text.toByteArray())

    @Test
    fun `a record reads back the same`() {
        assertEquals(record(), BaselineFile.decode(assertNotNull(BaselineFile.encode(record()))))
    }

    @Test
    fun `a bad header or an unknown or duplicate key is no record`() {
        val good = text()
        assertNull(decode(good.replaceFirst("testimpact-baseline 1", "testimpact-baseline 2")))
        assertNull(decode(good.replaceFirst("repo=", "repository=")))
        val lines = good.split('\n')
        assertNull(decode((listOf(lines[0], lines[1], lines[1]) + lines.drop(2)).joinToString("\n")))
        assertNull(decode(good.replaceFirst("task=:test", "task=:test\ntask=:test")))
        assertNull(decode(good.replaceFirst("task=", "other=")))
    }

    @Test
    fun `entries make it no record`() {
        val entry = SnapshotEntry(ChangeStatus.MODIFIED, "A.kt", "A.kt", "1".repeat(64), OutputFingerprint.NONE)
        assertNull(BaselineFile.encode(record(snapshot(listOf(entry)))))
        val withEntry = text().trimEnd('\n') + "\nentry=MODIFIED\tA.kt\tA.kt\t${"1".repeat(64)}\t${OutputFingerprint.NONE}\n"
        assertNull(decode(withEntry))
    }

    @Test
    fun `more than 64 KiB is no record`() {
        val bytes = BaselineFile.encode(record())!!
        val padded = bytes + ByteArray(BaselineFile.MAX_BYTES) { '\n'.code.toByte() }
        assertNull(BaselineFile.decode(padded))
        assertNull(BaselineFile.encode(record(snapshot().copy(toolchain = "x".repeat(BaselineFile.MAX_BYTES)))))
    }

    @Test
    fun `a commit that is not full hex is no record`() {
        listOf("abc123", "D".repeat(40), "g".repeat(40), "../" + "a".repeat(37)).forEach { bad ->
            assertNull(BaselineFile.encode(BaselineRecord(repo, build, bad, snapshot(mergeBase = bad))), bad)
            assertNull(decode(text().replace("commit=$commit", "commit=$bad")), bad)
        }
    }

    @Test
    fun `a commit that differs from the merge base of the snapshot is no record`() {
        assertNull(decode(text().replace("commit=$commit", "commit=${"e".repeat(40)}")))
    }

    @Test
    fun `a bad repository id is no record`() {
        assertNull(BaselineFile.encode(BaselineRecord("short", build, commit, snapshot())))
        assertNull(decode(text().replace("repo=$repo", "repo=${"A".repeat(64)}")))
    }

    @Test
    fun `a bad or missing build id is no record`() {
        assertNull(BaselineFile.encode(BaselineRecord(repo, "short", commit, snapshot())))
        assertNull(decode(text().replace("build=$build", "build=${"F".repeat(64)}")))
        assertNull(decode(text().replace("build=$build\n", "")))
    }

    @Test
    fun `bytes that are not utf-8 are no record`() {
        val bytes = BaselineFile.encode(record())!!.copyOf()
        bytes[bytes.size - 2] = 0xC3.toByte()
        assertNull(BaselineFile.decode(bytes))
    }

    @Test
    fun `a truncated embedded snapshot is no record`() {
        val good = text()
        assertNull(decode(good.substring(0, good.length - 40)))
        assertNull(decode(good.substringBefore("task=")))
        assertNull(decode(good.trimEnd('\n')))
    }

    @Test
    fun `a text without a snapshot is no record`() {
        assertNull(decode(""))
        assertNull(decode("testimpact-baseline 1\nrepo=$repo\nbuild=$build\ncommit=$commit\n"))
    }
}
