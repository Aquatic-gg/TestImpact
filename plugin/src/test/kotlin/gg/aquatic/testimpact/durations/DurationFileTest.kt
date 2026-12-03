package gg.aquatic.testimpact.durations

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DurationFileTest {
    @TempDir
    lateinit var temp: Path

    private fun read(text: String): DurationRead {
        val file = temp.resolve("x.txt")
        Files.writeString(file, text)
        return DurationFile.read(file)
    }

    private fun entry(name: String, millis: Long = 10, result: DurationResult = DurationResult.GREEN, run: Long = 0) =
        DurationEntry(name, millis, result, run)

    private val header = "testimpact-durations 1\nrun=2\n"

    @Test
    fun `round trip`() {
        val known = DurationFile.merge(null, listOf(entry("b.B", 5123), entry("a.A", 0, DurationResult.RED)))
        assertEquals(1, known.run)
        val text = DurationFile.render(known)
        assertEquals(
            "testimpact-durations 2\nrun=1\na.A\t0\tred\t1\t0\t1\t0\t0\t0\t0\nb.B\t5123\tgreen\t1\t0\t1\t5123\t5123\t0\t0\n",
            text,
        )
        assertEquals(known, read(text))
    }

    @Test
    fun `a version 1 file reads without loss and is rewritten as version 2`() {
        val old = assertIs<DurationRead.Known>(read(header + "a.A\t100\tgreen\t2\nb.B\t7\tred\t1\n"))
        assertEquals(DurationEntry("a.A", 100, DurationResult.GREEN, 2, 0, 1, 100, 100, 0, 0), old.entries["a.A"])
        val text = DurationFile.render(DurationFile.merge(old, listOf(entry("a.A", 300)), 1))
        assertTrue(text.startsWith("testimpact-durations 2\nrun=3\n"))
        val after = assertIs<DurationRead.Known>(read(text))
        assertEquals(DurationEntry("a.A", 300, DurationResult.GREEN, 3, 1, 2, 100, 300, 0, 3), after.entries["a.A"])
        assertEquals(DurationEntry("b.B", 7, DurationResult.RED, 1, 0, 1, 7, 7, 0, 0), after.entries["b.B"])
    }

    @Test
    fun `a skipped line of a version 1 file reads as no timed run and seeds no range`() {
        val old = assertIs<DurationRead.Known>(read(header + "a.A\t0\tskipped\t1\n"))
        assertEquals(DurationEntry("a.A", 0, DurationResult.SKIPPED, 1, 0, 0, 0, 0, 0, 0), old.entries["a.A"])
        val after = DurationFile.merge(old, listOf(entry("a.A", 400)), 1)
        assertEquals(DurationEntry("a.A", 400, DurationResult.GREEN, 3, 1, 1, 400, 400, 0, 3), after.entries["a.A"])
    }

    @Test
    fun `merge counts runs and folds the time range`() {
        var known = DurationFile.merge(null, listOf(entry("a.A", 500)))
        known = DurationFile.merge(known, listOf(entry("a.A", 100)))
        known = DurationFile.merge(known, listOf(entry("a.A", 900)))
        assertEquals(DurationEntry("a.A", 900, DurationResult.GREEN, 3, 0, 3, 100, 900, 0, 0), known.entries["a.A"])
    }

    @Test
    fun `merge remembers a forked red run and a single green run`() {
        var known = DurationFile.merge(null, listOf(entry("a.A", 5, DurationResult.RED)), 4)
        assertEquals(1, known.entries.getValue("a.A").forkedRedRun)
        assertEquals(0, known.entries.getValue("a.A").singleGreenRun)
        known = DurationFile.merge(known, listOf(entry("a.A", 5)), 1)
        val a = known.entries.getValue("a.A")
        assertEquals(1, a.forkedRedRun)
        assertEquals(2, a.singleGreenRun)
        assertEquals(1, a.forks)
        known = DurationFile.merge(known, listOf(entry("a.A", 5, DurationResult.RED)), 1)
        assertEquals(1, known.entries.getValue("a.A").forkedRedRun)
    }

    @Test
    fun `a skipped class keeps its recorded range`() {
        var known = DurationFile.merge(null, listOf(entry("a.A", 500)))
        known = DurationFile.merge(known, listOf(entry("a.A", 0, DurationResult.SKIPPED)))
        val a = known.entries.getValue("a.A")
        assertEquals(500, a.minMs)
        assertEquals(500, a.maxMs)
        assertEquals(1, a.runs)
        assertEquals(known, read(DurationFile.render(known)))
    }

    @Test
    fun `a skipped sample neither seeds the range nor counts as a run`() {
        var known = DurationFile.merge(null, listOf(entry("a.A", 3, DurationResult.SKIPPED)))
        val skipped = known.entries.getValue("a.A")
        assertEquals(0, skipped.runs)
        assertEquals(0, skipped.maxMs)
        assertEquals(known, read(DurationFile.render(known)))
        known = DurationFile.merge(known, listOf(entry("a.A", 1500)))
        val a = known.entries.getValue("a.A")
        assertEquals(1, a.runs)
        assertEquals(1500, a.minMs)
        assertEquals(1500, a.maxMs)
        assertEquals(emptyList(), DurationSummary.spread(known))
    }

    @Test
    fun `a time beyond the bound is clamped in a merge and damaged in a file`() {
        val known = DurationFile.merge(null, listOf(entry("a.A", Long.MAX_VALUE)))
        assertEquals(1_000_000_000_000L, known.entries.getValue("a.A").millis)
        assertEquals(known, read(DurationFile.render(known)))
        assertEquals(DurationRead.Damaged, read("testimpact-durations 1\nrun=1\na.A\t1000000000001\tgreen\t1\n"))
    }

    @Test
    fun `forged version 2 values read as damaged`() {
        val v2 = "testimpact-durations 2\nrun=2\n"
        val cases = mapOf(
            "max beyond the bound" to v2 + "a.A\t5\tgreen\t1\t1\t1\t5\t1000000000001\t0\t0\n",
            "time below min" to v2 + "a.A\t5\tgreen\t1\t1\t1\t6\t9\t0\t0\n",
            "time above max" to v2 + "a.A\t50\tgreen\t1\t1\t1\t6\t9\t0\t0\n",
            "forks too many" to v2 + "a.A\t5\tgreen\t1\t10001\t1\t5\t5\t0\t0\n",
            "runs zero" to v2 + "a.A\t5\tgreen\t1\t1\t0\t5\t5\t0\t0\n",
            "runs beyond file run" to v2 + "a.A\t5\tgreen\t1\t1\t3\t5\t5\t0\t0\n",
            "min above max" to v2 + "a.A\t5\tgreen\t1\t1\t1\t9\t5\t0\t0\n",
            "forked red beyond file run" to v2 + "a.A\t5\tgreen\t1\t1\t1\t5\t5\t3\t0\n",
            "single green beyond file run" to v2 + "a.A\t5\tgreen\t1\t1\t1\t5\t5\t0\t3\n",
            "huge min" to v2 + "a.A\t5\tgreen\t1\t1\t1\t99999999999999999999\t5\t0\t0\n",
            "negative forks" to v2 + "a.A\t5\tgreen\t1\t-1\t1\t5\t5\t0\t0\n",
            "version 1 columns" to v2 + "a.A\t5\tgreen\t1\n",
            "nine columns" to v2 + "a.A\t5\tgreen\t1\t1\t1\t5\t5\t0\n",
        )
        for ((label, text) in cases) assertEquals(DurationRead.Damaged, read(text), label)
    }

    @Test
    fun `a missing file is none`() {
        assertEquals(DurationRead.None, DurationFile.read(temp.resolve("absent.txt")))
    }

    @Test
    fun `a file without classes reads`() {
        assertEquals(DurationRead.Known(2, emptyMap()), read(header))
    }

    @Test
    fun `a crlf file reads`() {
        val known = DurationFile.merge(null, listOf(entry("a.A")))
        assertEquals(known, read(DurationFile.render(known).replace("\n", "\r\n")))
    }

    @Test
    fun `damaged and foreign files read as damaged`() {
        val cases = mapOf(
            "empty" to "",
            "other header" to "something\nrun=1\n",
            "version 3" to "testimpact-durations 3\nrun=1\n",
            "missing run" to "testimpact-durations 1\na.A\t1\tgreen\t1\n",
            "zero run" to "testimpact-durations 1\nrun=0\n",
            "negative run" to "testimpact-durations 1\nrun=-1\n",
            "text run" to "testimpact-durations 1\nrun=x\n",
            "too few fields" to header + "a.A\t1\tgreen\n",
            "too many fields" to header + "a.A\t1\tgreen\t1\t1\n",
            "negative millis" to header + "a.A\t-1\tgreen\t1\n",
            "text millis" to header + "a.A\tfast\tgreen\t1\n",
            "unknown result" to header + "a.A\t1\tblue\t1\n",
            "run beyond file run" to header + "a.A\t1\tgreen\t3\n",
            "run zero" to header + "a.A\t1\tgreen\t0\n",
            "duplicate" to header + "a.A\t1\tgreen\t1\na.A\t2\tgreen\t1\n",
            "blank line" to header + "\na.A\t1\tgreen\t1\n",
            "glob name" to header + "a*b\t1\tgreen\t1\n",
            "empty name" to header + "\t1\tgreen\t1\n",
            "huge number" to header + "a.A\t99999999999999999999\tgreen\t1\n",
        )
        for ((label, text) in cases) assertEquals(DurationRead.Damaged, read(text), label)
    }

    @Test
    fun `a file over the size limit is damaged`() {
        val file = temp.resolve("big.txt")
        Files.write(file, ByteArray(2 shl 20) { 'a'.code.toByte() })
        assertEquals(DurationRead.Damaged, DurationFile.read(file))
    }

    @Test
    fun `invalid utf-8 is damaged`() {
        val file = temp.resolve("bad.txt")
        Files.write(file, byteArrayOf(0xC3.toByte(), 0x28))
        assertEquals(DurationRead.Damaged, DurationFile.read(file))
    }

    @Test
    fun `a directory in place of the file is damaged`() {
        assertEquals(DurationRead.Damaged, DurationFile.read(Files.createDirectories(temp.resolve("dir.txt"))))
    }

    @Test
    fun `more classes than the limit are damaged`() {
        val many = (1..DurationFile.MAX_CLASSES).joinToString("") { "c.C$it\t1\tgreen\t1\n" }
        assertIs<DurationRead.Known>(read(header + many))
        assertEquals(DurationRead.Damaged, read(header + many + "c.Extra\t1\tgreen\t1\n"))
    }

    @Test
    fun `a refused name is left out of the merge`() {
        val known = DurationFile.merge(null, listOf(entry("a.A"), entry("bad\nname"), entry("x*y"), entry("")))
        assertEquals(setOf("a.A"), known.entries.keys)
        assertEquals(known, read(DurationFile.render(known)))
    }

    @Test
    fun `merge replaces a run class and keeps one that did not run`() {
        val first = DurationFile.merge(null, listOf(entry("a.A", 100), entry("b.B", 200, DurationResult.RED)))
        val second = DurationFile.merge(first, listOf(entry("a.A", 7), entry("c.C", 3)))
        assertEquals(2, second.run)
        assertEquals(
            DurationEntry("a.A", 7, DurationResult.GREEN, 2, 0, 2, 7, 100, 0, 0),
            second.entries["a.A"],
        )
        assertEquals(entry("b.B", 200, DurationResult.RED, 1), second.entries["b.B"])
        assertEquals(entry("c.C", 3, DurationResult.GREEN, 2), second.entries["c.C"])
    }

    @Test
    fun `merge clamps a negative duration`() {
        assertEquals(0, DurationFile.merge(null, listOf(entry("a.A", -5))).entries.getValue("a.A").millis)
    }

    @Test
    fun `merge drops the oldest runs first over the class limit`() {
        val old = DurationFile.merge(null, (1..DurationFile.MAX_CLASSES).map { entry("old.C$it") })
        val merged = DurationFile.merge(old, (1..100).map { entry("new.C$it") })
        assertEquals(DurationFile.MAX_CLASSES, merged.entries.size)
        assertTrue((1..100).all { "new.C$it" in merged.entries })
        assertEquals(100, merged.entries.values.count { it.run == 2L })
        assertEquals(DurationFile.MAX_CLASSES - 100, merged.entries.values.count { it.run == 1L })
    }

    @Test
    fun `merge keeps the file within the byte limit and readable`() {
        val first = DurationFile.merge(null, (1..4_000).map { entry("p." + "a".repeat(200) + it) })
        val second = DurationFile.merge(first, (1..4_000).map { entry("q." + "b".repeat(200) + it) })
        val text = DurationFile.render(second)
        assertTrue(text.toByteArray().size <= DurationFile.MAX_BYTES)
        assertTrue(second.entries.keys.any { it.startsWith("q.") })
        assertTrue(second.entries.size < 8_000)
        assertEquals(second, read(text))
        assertEquals(4_000, second.entries.values.count { it.run == 2L })
    }
}
