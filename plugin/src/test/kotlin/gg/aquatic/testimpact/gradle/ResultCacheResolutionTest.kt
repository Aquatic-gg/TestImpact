package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.gradle.internal.IncrementalResolution
import gg.aquatic.testimpact.gradle.internal.ResultCacheResolution
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResultCacheResolutionTest {

    private fun message(gradleProperty: String?, env: String?, dsl: Boolean?): String =
        assertFailsWith<IllegalArgumentException> { ResultCacheResolution.resolve(gradleProperty, env, dsl) }.message.orEmpty()

    @Test
    fun `no source gives off`() {
        assertFalse(ResultCacheResolution.resolve(null, null, null))
    }

    @Test
    fun `the sources win in the order property, environment, dsl`() {
        assertTrue(ResultCacheResolution.resolve(null, null, true))
        assertTrue(ResultCacheResolution.resolve(null, "true", false))
        assertFalse(ResultCacheResolution.resolve("false", "true", true))
        assertTrue(ResultCacheResolution.resolve(" ", "", true))
    }

    @Test
    fun `an invalid value names its source and the allowed values`() {
        val property = message("yes", null, null)
        val environment = message(null, "1", null)

        assertTrue("Gradle property 'testImpact.resultCache'" in property, property)
        assertTrue("true, false" in property, property)
        assertTrue("environment variable 'TEST_IMPACT_RESULT_CACHE'" in environment, environment)
    }

    @Test
    fun `a hostile value is shortened and stripped of control characters`() {
        val text = message("a\nb" + "x".repeat(200), null, null)

        assertTrue('\n' !in text)
        assertTrue(text.length < 200, text)
    }

    @Test
    fun `the incremental messages keep their text`() {
        val text = assertFailsWith<IllegalArgumentException> { IncrementalResolution.resolve("yes", null, null) }.message

        assertEquals("Gradle property 'testImpact.incremental' is 'yes', expected one of: true, false", text)
    }
}
