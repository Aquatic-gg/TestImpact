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
        assertEquals("testimpact-durations 1\nrun=1\na.A\t0\tred\t1\nb.B\t5123\tgreen\t1\n", text)
        assertEquals(known, read(text))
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
            "version 2" to "testimpact-durations 2\nrun=1\n",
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
        assertEquals(entry("a.A", 7, DurationResult.GREEN, 2), second.entries["a.A"])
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
