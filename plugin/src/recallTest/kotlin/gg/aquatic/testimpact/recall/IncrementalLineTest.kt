package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome
import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome.State
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IncrementalLineTest {

    @Test
    fun `no snapshot reads as none`() {
        assertEquals(IncrementalLine(State.NONE), IncrementalLine.parse("no snapshot, measured from the git base"))
    }

    @Test
    fun `a refused snapshot keeps its reason`() {
        assertEquals(
            IncrementalLine(State.IGNORED, reason = "base"),
            IncrementalLine.parse("snapshot 0123456789ab not used (base), measured from the git base"),
        )
    }

    @Test
    fun `a used snapshot keeps the number of files that differ with and without the git figure`() {
        val used = "compared with snapshot 0123456789ab of 2026-01-01T00:00:00Z: 2 of 5 changed files differ"
        assertEquals(IncrementalLine(State.USED, delta = 2), IncrementalLine.parse(used))
        assertEquals(IncrementalLine(State.USED, delta = 2), IncrementalLine.parse("$used, the git diff would select 7"))
        assertEquals(
            IncrementalLine(State.USED, delta = 0),
            IncrementalLine.parse("compared with snapshot 0123456789ab of 2026-01-01T00:00:00Z: 0 changed files differ"),
        )
    }

    @Test
    fun `a used baseline keeps its commit`() {
        val commit = "0123456789abcdef0123456789abcdef01234567"
        assertEquals(
            IncrementalLine(State.USED, delta = 1, baseline = commit),
            IncrementalLine.parse("compared with baseline $commit of 2026-01-01T00:00:00Z: 1 of 1 changed files differ"),
        )
        assertEquals(
            IncrementalLine(State.IGNORED, reason = "toolchain"),
            IncrementalLine.parse("baseline $commit not used (toolchain), measured from the git base"),
        )
    }

    @Test
    fun `text in no known form is not a line`() {
        assertNull(IncrementalLine.parse("something else"))
    }

    @Test
    fun `every text the plugin describes parses back to its state`() {
        val used = IncrementalOutcome(State.USED, snapshotId = "abc", writtenAt = "2026-01-01T00:00:00Z", delta = listOf("a", "b"))
        assertEquals(IncrementalLine(State.USED, delta = 2), IncrementalLine.parse(used.describe(5)))
        assertEquals(IncrementalLine(State.USED, delta = 2), IncrementalLine.parse(used.describe(null)))
        assertEquals(IncrementalLine(State.NONE), IncrementalLine.parse(IncrementalOutcome(State.NONE).describe(1)))
        val ignored = IncrementalOutcome(State.IGNORED, reason = "filter", snapshotId = "abc")
        assertEquals(IncrementalLine(State.IGNORED, reason = "filter"), IncrementalLine.parse(ignored.describe(1)))
    }

    @Test
    fun `the console yields one line per task and a missing line is absent`() {
        val output = """
            |> Task :a:test
            |TestImpact :a:test: 1 of 4 classes selected; incremental: no snapshot, measured from the git base
            |TestImpact :b:test: all classes run (first-run)
            |TestImpact :c:test: 2 of 4 classes selected; incremental: snapshot ab not used (base), measured from the git base
        """.trimMargin()
        val lines = IncrementalLine.fromConsole(output)
        assertEquals(setOf(":a:test", ":c:test"), lines.keys)
        assertEquals(State.NONE, lines.getValue(":a:test").state)
        assertEquals("base", lines.getValue(":c:test").reason)
        assertTrue(IncrementalLine.fromConsole("nothing here").isEmpty())
    }

    @Test
    fun `a line in an unknown form is reported with its task`() {
        val unreadable = mutableListOf<String>()
        val lines = IncrementalLine.fromConsole("TestImpact :a:test: x; incremental: brand new wording", unreadable)
        assertTrue(lines.isEmpty())
        assertEquals(listOf(":a:test: brand new wording"), unreadable)
    }
}
