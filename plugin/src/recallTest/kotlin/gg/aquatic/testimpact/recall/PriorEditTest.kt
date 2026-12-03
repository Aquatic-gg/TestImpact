package gg.aquatic.testimpact.recall

import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PriorEditTest {

    private fun edit(text: String, tag: String = "A") =
        String(PriorEdit.apply(text.toByteArray(StandardCharsets.ISO_8859_1), tag), StandardCharsets.ISO_8859_1)

    @Test
    fun `only java and kotlin files take a comment`() {
        assertTrue(PriorEdit.supports("a/src/main/java/A.java"))
        assertTrue(PriorEdit.supports("a/src/main/kotlin/A.KT"))
        assertFalse(PriorEdit.supports("a/src/main/resources/a.yml"))
    }

    @Test
    fun `the comment is appended and every earlier line stays where it was`() {
        val original = "class A {\n    int x;\n}\n"
        val edited = edit(original)
        assertEquals(original + "// recall-prior A\n", edited)
        assertEquals(original.lines().dropLast(1), edited.lines().take(3))
    }

    @Test
    fun `a file with windows line endings keeps them and one without a final newline gets one`() {
        assertEquals("a\r\nb\r\n// recall-prior B\r\n", edit("a\r\nb\r\n", "B"))
        assertEquals("a\nb\n// recall-prior A\n", edit("a\nb"))
        assertEquals("a\r\nb\r\n// recall-prior A\r\n", edit("a\r\nb"))
    }

    @Test
    fun `different tags make different files and non ascii bytes survive`() {
        assertNotEquals(edit("class A\n", "A"), edit("class A\n", "B"))
        assertTrue(edit("// é\n").startsWith("// é\n"))
    }

    @Test
    fun `a mutant of the original still applies on top of the prior edit`() {
        val path = "a/src/main/java/A.java"
        val original = "class A {\r\n    boolean f(int x) {\r\n        if (x > 0) {\r\n            return true;\r\n        }\r\n        return false;\r\n    }\r\n}\r\n"
        val mutant = SourceMutator.enumerate(path, original).first { it.kind == MutantKind.NEGATE_CONDITION }
        val onOriginal = assertNotNull(SourceMutator.apply(original, mutant))
        val onEdited = assertNotNull(SourceMutator.apply(edit(original), mutant))
        assertEquals(edit(onOriginal), onEdited)
    }
}
