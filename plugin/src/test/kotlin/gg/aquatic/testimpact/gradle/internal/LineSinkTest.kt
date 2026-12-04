package gg.aquatic.testimpact.gradle.internal

import kotlin.test.Test
import kotlin.test.assertEquals

class LineSinkTest {

    private fun lines(vararg chunks: String): List<String> {
        val seen = ArrayList<String>()
        LineSink { seen += it }.use { sink -> for (chunk in chunks) sink.write(chunk.toByteArray()) }
        return seen
    }

    @Test
    fun `complete lines are delivered once and a last unterminated line on close`() {
        assertEquals(listOf("a", "b", "c"), lines("a\nb\n", "c"))
    }

    @Test
    fun `a line split across writes is joined and a carriage return dropped`() {
        assertEquals(listOf("hello world", ""), lines("hel", "lo wor", "ld\r\n\n"))
    }

    @Test
    fun `nothing is delivered for no output`() {
        assertEquals(emptyList(), lines())
    }
}
