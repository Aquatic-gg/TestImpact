package gg.aquatic.testimpact.recall

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ClassPropertyTest {

    private val gate = "// note\npackage m\n\nimport x.Y\n\nobject Gate {\n    fun open(x: Int): Boolean = x > 0\n}\n"

    @Test
    fun `the property goes before the brace that closes the class and no line above it moves`() {
        assertEquals(
            "// note\npackage m\n\nimport x.Y\n\nobject Gate {\n    fun open(x: Int): Boolean = x > 0\n    ${ClassProperty.DURATION}\n}\n",
            ClassProperty.withProperty(gate, ClassProperty.DURATION),
        )
        assertEquals(7, ClassProperty.insertionLine(gate))
        assertEquals("m.Gate", ClassProperty.className(gate))
    }

    @Test
    fun `a windows file keeps its line endings and a file without a package names the simple class`() {
        val text = "data class Pair(val a: Int) {\r\n    fun b() = a\r\n}\r\n"

        assertEquals("data class Pair(val a: Int) {\r\n    fun b() = a\r\n    ${ClassProperty.CLOCK}\r\n}\r\n", ClassProperty.withProperty(text, ClassProperty.CLOCK))
        assertEquals("Pair", ClassProperty.className(text))
    }

    @Test
    fun `only a single plain class or object with a body that reads nothing the cache refuses qualifies`() {
        val unsuitable = listOf(
            "object A {\n}\nobject B {\n}\n",
            "sealed class A {\n}\n",
            "interface A {\n}\n",
            "inline fun f() = 1\n",
            "data class A(val x: Int)\n",
            "object A {\n    fun f() = System.nanoTime()\n}\n",
            "object A {\n    fun f() = A::class.java.getResourceAsStream(\"/x\")\n}\n",
            "object A {\n    fun f() = 1\n}\nfun g() = 2\n",
            "object A {\n    fun f() = 1\n}\n// trailing\n",
        )
        for (text in unsuitable) {
            assertNull(ClassProperty.insertionLine(text), text)
            assertNull(ClassProperty.withProperty(text, ClassProperty.DURATION), text)
            assertNull(ClassProperty.className(text), text)
        }
    }

    @Test
    fun `the bytes are edited as text without recoding`() {
        val bytes = "class A {\n    // é\n}\n".toByteArray(Charsets.ISO_8859_1)

        val edited = ClassProperty.withProperty(bytes, ClassProperty.DURATION)

        assertEquals("class A {\n    // é\n    ${ClassProperty.DURATION}\n}\n", edited?.toString(Charsets.ISO_8859_1))
    }
}
