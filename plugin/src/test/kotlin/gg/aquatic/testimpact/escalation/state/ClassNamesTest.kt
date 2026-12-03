package gg.aquatic.testimpact.escalation.state

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClassNamesTest {
    private val refused = mapOf(
        "line feed" to "a\nb",
        "carriage return" to "a\rb",
        "tab" to "a\tb",
        "control char" to "a\u0001b",
        "next line" to "a\u0085b",
        "line separator" to "a b",
        "format char" to "a​b",
        "lone surrogate" to "a\uD800b",
        "semicolon" to "a;b",
        "bracket" to "a[b",
        "slash" to "a/b",
        "glob" to "a*b",
        "empty" to "",
        "long" to "a".repeat(ClassNames.MAX_LENGTH + 1),
    )

    private val accepted = listOf(
        "app.x() says y",
        "app.Calc (1)",
        "app.\$Odd name",
        "app.Ünï",
        "app.a=b",
        " app.Padded ",
        "app.😀",
        "a".repeat(ClassNames.MAX_LENGTH),
    )

    @Test
    fun `refused names`() {
        for ((label, name) in refused) assertFalse(ClassNames.isValid(name), label)
    }

    @Test
    fun `accepted names`() {
        for (name in accepted) assertTrue(ClassNames.isValid(name), name)
    }

    @Test
    fun `outer class of a nested name`() {
        assertEquals("app.A", ClassNames.outer("app.A\$B"))
        assertEquals("app.A", ClassNames.outer("app.A\$B\$C"))
        assertEquals("app.A", ClassNames.outer("app.A"))
        assertEquals("A", ClassNames.outer("A\$B"))
        assertEquals("app.\$Odd", ClassNames.outer("app.\$Odd"))
    }
}
