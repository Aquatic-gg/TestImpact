package gg.aquatic.testimpact.results

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ResultEntryTest {
    private val repo = "a".repeat(64)
    private val entry = ResultEntry(repo, 3, "run-1", Instant.parse("2026-01-02T03:04:05Z"), ":plugin:test")

    private fun text(vararg lines: String) = (lines.joinToString("\n") + "\n").toByteArray()

    private val valid = arrayOf("testimpact-result 1 $repo", "runs=3", "run=run-1", "at=2026-01-02T03:04:05Z", "task=:plugin:test")

    private fun rejected(bytes: ByteArray, repoId: String = repo) {
        assertFailsWith<IllegalArgumentException> { ResultEntry.parse(bytes, repoId) }
    }

    @Test
    fun `an entry survives a round trip`() {
        assertEquals(entry, ResultEntry.parse(entry.encode(), repo))
        assertEquals(text(*valid).toList(), entry.encode().toList())
    }

    @Test
    fun `an entry of another repository is foreign`() {
        rejected(entry.encode(), "b".repeat(64))
    }

    @Test
    fun `the run count must be a plain number from one to one million`() {
        for (runs in listOf("0", "-1", "1000001", "03", "+3", "3 ", "x", "", "99999999999999")) {
            rejected(text(valid[0], "runs=$runs", valid[2], valid[3], valid[4]))
        }
        assertEquals(1_000_000, ResultEntry.parse(text(valid[0], "runs=1000000", valid[2], valid[3], valid[4]), repo).runs)
    }

    @Test
    fun `a wrong header, missing line, extra line, wrong order or missing final newline is rejected`() {
        rejected(text("testimpact-result 2 $repo", *valid.drop(1).toTypedArray()))
        rejected(text("testimpact-result 1  $repo", *valid.drop(1).toTypedArray()))
        rejected(text(*valid.take(4).toTypedArray()))
        rejected(text(*valid, "extra=1"))
        rejected(text(valid[0], valid[2], valid[1], valid[3], valid[4]))
        rejected(valid.joinToString("\n").toByteArray())
        rejected(ByteArray(0))
    }

    @Test
    fun `a bad run id, time or task is rejected`() {
        rejected(text(valid[0], valid[1], "run=has space", valid[3], valid[4]))
        rejected(text(valid[0], valid[1], "run=" + "x".repeat(65), valid[3], valid[4]))
        rejected(text(valid[0], valid[1], valid[2], "at=yesterday", valid[4]))
        rejected(text(valid[0], valid[1], valid[2], valid[3], "task="))
        rejected(text(valid[0], valid[1], valid[2], valid[3], "task=" + "t".repeat(257)))
    }

    @Test
    fun `an input over four kibibytes or with bytes that are not UTF-8 is rejected`() {
        rejected(entry.encode() + ByteArray(ResultEntry.MAX_BYTES))
        rejected(byteArrayOf(0xC3.toByte(), 0x28) + entry.encode())
    }

    @Test
    fun `an entry cannot be built from values that would not parse back`() {
        assertFailsWith<IllegalArgumentException> { ResultEntry(repo, 0, "r", Instant.EPOCH, ":t") }
        assertFailsWith<IllegalArgumentException> { ResultEntry(repo, 1, "r", Instant.EPOCH, ":t\nruns=9") }
        assertFailsWith<IllegalArgumentException> { ResultEntry("short", 1, "r", Instant.EPOCH, ":t") }
    }
}
