package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.gradle.internal.AutoForksResolution
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoForksResolutionTest {

    private fun message(gradleProperty: String?, env: String?, dsl: Boolean?): String =
        assertFailsWith<IllegalArgumentException> { AutoForksResolution.resolve(gradleProperty, env, dsl) }.message.orEmpty()

    @Test
    fun `no source gives off`() {
        assertFalse(AutoForksResolution.resolve(null, null, null))
    }

    @Test
    fun `the dsl is used when nothing else is set`() {
        assertTrue(AutoForksResolution.resolve(null, null, true))
        assertFalse(AutoForksResolution.resolve(null, null, false))
    }

    @Test
    fun `the gradle property beats the environment and the dsl`() {
        assertTrue(AutoForksResolution.resolve("true", "false", false))
        assertFalse(AutoForksResolution.resolve("false", "true", true))
    }

    @Test
    fun `the environment beats the dsl`() {
        assertTrue(AutoForksResolution.resolve(null, "true", false))
        assertFalse(AutoForksResolution.resolve(null, "false", true))
    }

    @Test
    fun `blank values count as unset and the others are trimmed and case-insensitive`() {
        assertTrue(AutoForksResolution.resolve("  ", "", true))
        assertTrue(AutoForksResolution.resolve("  TRUE\t", null, null))
    }

    @Test
    fun `an invalid gradle property names the property and the allowed values`() {
        val text = message("yes", null, null)

        assertTrue("Gradle property 'testImpact.autoForks'" in text, text)
        assertTrue("'yes'" in text, text)
        assertTrue("true, false" in text, text)
    }

    @Test
    fun `an invalid environment value names the variable`() {
        assertTrue("TEST_IMPACT_AUTO_FORKS" in message(null, "1", null))
    }

    @Test
    fun `only the winning source is checked`() {
        assertEquals(false, AutoForksResolution.resolve("false", "bogus", null))
    }

    @Test
    fun `a hostile value is shortened and stripped of control characters`() {
        val text = message("a\nb" + "x".repeat(200), null, null)

        assertTrue('\n' !in text)
        assertTrue(text.length < 200, text)
    }
}
