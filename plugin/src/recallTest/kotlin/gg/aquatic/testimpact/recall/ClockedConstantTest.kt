package gg.aquatic.testimpact.recall

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ClockedConstantTest {

    private val declaration = "val recallClock: Long = System.currentTimeMillis()"

    @Test
    fun `the property goes after the last constant and no constant line moves`() {
        val text = "object D {\n    const val A = 1\n    const val B = \"x\"\n\n    fun f() = 1\n}\n"

        assertEquals("object D {\n    const val A = 1\n    const val B = \"x\"\n    $declaration\n\n    fun f() = 1\n}\n", ClockedConstant.withClock(text))
        assertEquals(3, ClockedConstant.insertionLine(text))
    }

    @Test
    fun `a windows file keeps its line endings`() {
        val text = "object D {\r\n    const val A = 1\r\n}\r\n"

        assertEquals("object D {\r\n    const val A = 1\r\n    $declaration\r\n}\r\n", ClockedConstant.withClock(text))
    }

    @Test
    fun `a file without a trailing newline gets one before the property`() {
        assertEquals("const val A = 1\n$declaration", ClockedConstant.withClock("const val A = 1"))
    }

    @Test
    fun `a file without a constant on a line of its own is left alone`() {
        val text = "object D {\n    val a = 1\n    const val B = compute()\n}\n"

        assertNull(ClockedConstant.withClock(text))
        assertNull(ClockedConstant.insertionLine(text))
        assertNull(ClockedConstant.withClock(text.toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun `the bytes are edited as text without recoding`() {
        val bytes = "const val A = 1\n// é\n".toByteArray(Charsets.ISO_8859_1)

        val edited = ClockedConstant.withClock(bytes)

        assertEquals("const val A = 1\n$declaration\n// é\n", String(checkNotNull(edited), Charsets.ISO_8859_1))
    }
}
