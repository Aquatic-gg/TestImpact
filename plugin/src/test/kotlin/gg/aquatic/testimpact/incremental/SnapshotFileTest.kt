package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeStatus
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SnapshotFileTest {
    @TempDir
    lateinit var temp: Path

    private val hash = "a".repeat(64)

    private fun file(): Path = temp.resolve("incremental").resolve("test.snapshot")

    private fun entry(path: String, content: String = hash) =
        SnapshotEntry(ChangeStatus.MODIFIED, path, path, content, OutputFingerprint.NONE)

    private fun snapshot(entries: List<SnapshotEntry> = listOf(entry("a/A.kt"), entry("b/B.kt"))) = TreeSnapshot(
        pluginVersion = "1.2.3",
        task = ":test",
        writtenAt = "2026-12-02T10:15:30Z",
        baseRef = "origin/main",
        baseCommit = "c".repeat(40),
        mergeBase = "d".repeat(40),
        toolchain = "17|vendor",
        settings = hash,
        filter = "b".repeat(64),
        selection = "e".repeat(64),
        entries = entries,
    )

    private fun lines(snapshot: TreeSnapshot = snapshot()): MutableList<String> =
        SnapshotFile.render(snapshot).trimEnd('\n').split('\n').toMutableList()

    private fun readBack(text: String): TreeSnapshot? {
        Files.createDirectories(file().parent)
        Files.writeString(file(), text)
        return SnapshotFile.read(file())
    }

    @Test
    fun `a written snapshot reads back the same`() {
        assertTrue(SnapshotFile.write(file(), snapshot()))
        assertEquals(snapshot(), SnapshotFile.read(file()))
    }

    @Test
    fun `entries are written sorted and every status and a rename pair survive`() {
        val rename = SnapshotEntry(ChangeStatus.RENAMED, "old/O.kt", "new/N.kt", hash, "f".repeat(64))
        val deleted = SnapshotEntry(ChangeStatus.DELETED, "gone.kt", null, ContentHash.ABSENT, OutputFingerprint.NONE)
        val opaque = SnapshotEntry(ChangeStatus.UNTRACKED, null, "dir", ContentHash.OPAQUE, OutputFingerprint.OPAQUE)
        val written = snapshot(listOf(rename, entry("z.kt"), deleted, opaque))

        assertTrue(SnapshotFile.write(file(), written))
        val read = SnapshotFile.read(file())

        assertEquals(written.entries.toSet(), read?.entries?.toSet())
        val text = SnapshotFile.render(written).lines().filter { it.startsWith("entry=") }
        assertEquals(text.sorted(), text)
    }

    @Test
    fun `a snapshot over the byte limit is refused although it is under it in characters`() {
        val multibyte = snapshot(listOf(entry("é".repeat(200) + "/A.kt")))
        val text = SnapshotFile.render(multibyte)
        val bytes = text.toByteArray(Charsets.UTF_8).size
        val limit = (text.length + bytes) / 2
        assertTrue(text.length <= limit && limit < bytes)

        assertFalse(SnapshotFile.write(file(), multibyte, maxBytes = limit))
        assertFalse(Files.exists(file()))
        assertTrue(SnapshotFile.write(file(), multibyte, maxBytes = bytes))
        assertEquals(multibyte, SnapshotFile.read(file()))
    }

    @Test
    fun `the id is stable and follows the content`() {
        val text = SnapshotFile.render(snapshot())

        assertEquals(12, SnapshotFile.id(text).length)
        assertEquals(SnapshotFile.id(text), SnapshotFile.id(SnapshotFile.render(snapshot())))
        assertNotEquals(SnapshotFile.id(text), SnapshotFile.id(SnapshotFile.render(snapshot(listOf(entry("a/A.kt"))))))
    }

    @Test
    fun `a missing file is no snapshot`() {
        assertNull(SnapshotFile.read(file()))
    }

    @Test
    fun `an oversized file is no snapshot`() {
        Files.createDirectories(file().parent)
        Files.write(file(), ByteArray(SnapshotFile.MAX_BYTES + 1) { 'x'.code.toByte() })

        assertNull(SnapshotFile.read(file()))
    }

    @Test
    fun `bytes that are not utf-8 are no snapshot`() {
        Files.createDirectories(file().parent)
        Files.write(file(), SnapshotFile.render(snapshot()).toByteArray() + byteArrayOf(0xC3.toByte(), 0x28, '\n'.code.toByte()))

        assertNull(SnapshotFile.read(file()))
    }

    @Test
    fun `another version or a foreign header is no snapshot`() {
        val text = lines().also { it[0] = "testimpact-incremental 2" }.joinToString("\n", postfix = "\n")
        assertNull(readBack(text))
        assertNull(readBack("something else\n"))
        assertNull(readBack(""))
    }

    @Test
    fun `a duplicate key is no snapshot`() {
        val text = (lines() + "task=:other").joinToString("\n", postfix = "\n")

        assertNull(readBack(text))
    }

    @Test
    fun `a missing or unknown key is no snapshot`() {
        assertNull(readBack(lines().filterNot { it.startsWith("filter=") }.joinToString("\n", postfix = "\n")))
        assertNull(readBack((lines() + "extra=1").joinToString("\n", postfix = "\n")))
        assertNull(readBack((lines() + "no equals sign").joinToString("\n", postfix = "\n")))
    }

    @Test
    fun `a text without a final newline or with a carriage return is no snapshot`() {
        assertNull(readBack(lines().joinToString("\n")))
        assertNull(readBack(lines().joinToString("\r\n", postfix = "\r\n")))
    }

    @Test
    fun `a bad hash or time is no snapshot`() {
        for (key in listOf("settings", "filter", "selection")) {
            val upper = lines().map { if (it.startsWith("$key=")) "$key=" + "A".repeat(64) else it }
            assertNull(readBack(upper.joinToString("\n", postfix = "\n")), key)
            val short = lines().map { if (it.startsWith("$key=")) "$key=abc" else it }
            assertNull(readBack(short.joinToString("\n", postfix = "\n")), key)
        }
        val time = lines().map { if (it.startsWith("written-at=")) "written-at=yesterday" else it }
        assertNull(readBack(time.joinToString("\n", postfix = "\n")))
    }

    @Test
    fun `a malformed entry is no snapshot`() {
        val bad = listOf(
            "entry=MODIFIED\ta.kt\ta.kt\t${"z".repeat(64)}\t-",
            "entry=MODIFIED\ta.kt\ta.kt\t$hash\tnot-hex",
            "entry=NOPE\ta.kt\ta.kt\t$hash\t-",
            "entry=MODIFIED\ta.kt\ta.kt\t$hash",
            "entry=MODIFIED\t\t\t$hash\t-",
        )
        for (line in bad) {
            assertNull(readBack((lines(snapshot(emptyList())) + line).joinToString("\n", postfix = "\n")), line)
        }
    }

    @Test
    fun `a line over the limit is no snapshot`() {
        val long = lines(snapshot(listOf(entry("p/" + "x".repeat(SnapshotFile.MAX_LINE)))))

        assertNull(readBack(long.joinToString("\n", postfix = "\n")))
        assertFalse(SnapshotFile.write(file(), snapshot(listOf(entry("p/" + "x".repeat(SnapshotFile.MAX_LINE))))))
    }

    @Test
    fun `more entries than the limit are no snapshot`() {
        val many = (0..SnapshotFile.MAX_ENTRIES).map { entry("f/$it.kt") }

        assertFalse(SnapshotFile.write(file(), snapshot(many)))
        assertNull(SnapshotFile.read(file()))
    }

    @Test
    fun `the limit itself is accepted`() {
        val many = (1..SnapshotFile.MAX_ENTRIES).map { entry("f/$it.kt") }

        assertTrue(SnapshotFile.write(file(), snapshot(many)))
        assertEquals(SnapshotFile.MAX_ENTRIES, SnapshotFile.read(file())?.entries?.size)
    }

    @Test
    fun `a path or value with a control character is refused`() {
        for (path in listOf("a\tb.kt", "a\nb.kt", "a\rb.kt")) {
            assertFailsWith<IllegalArgumentException> { SnapshotFile.render(snapshot(listOf(entry(path)))) }
            assertFalse(SnapshotFile.write(file(), snapshot(listOf(entry(path)))))
        }
        assertFalse(SnapshotFile.write(file(), snapshot().copy(task = ":test\nsettings=" + hash)))
        assertFalse(Files.exists(file()))
    }

    @Test
    fun `an empty toolchain and an empty diff are valid`() {
        val written = snapshot(emptyList()).copy(toolchain = "")

        assertTrue(SnapshotFile.write(file(), written))
        assertEquals(written, SnapshotFile.read(file()))
    }

    @Test
    fun `a failed write leaves the earlier file untouched`() {
        assertTrue(SnapshotFile.write(file(), snapshot()))
        val before = Files.readAllBytes(file())

        assertFalse(SnapshotFile.write(file(), snapshot(listOf(entry("a\tb")))))

        assertTrue(before.contentEquals(Files.readAllBytes(file())))
    }
}
