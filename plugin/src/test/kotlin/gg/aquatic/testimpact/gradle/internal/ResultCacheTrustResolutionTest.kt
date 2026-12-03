package gg.aquatic.testimpact.gradle.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ResultCacheTrustResolutionTest {

    @Test
    fun `nothing set trusts nothing`() {
        assertEquals(emptyList(), ResultCacheTrustResolution.resolve(null, null, emptySet()))
    }

    @Test
    fun `the gradle property beats the environment and the dsl`() {
        assertEquals(listOf("random"), ResultCacheTrustResolution.resolve("random", "clock", setOf("p.A")))
    }

    @Test
    fun `the environment beats the dsl`() {
        assertEquals(listOf("clock"), ResultCacheTrustResolution.resolve(null, "clock", setOf("p.A")))
    }

    @Test
    fun `a blank value counts as unset`() {
        assertEquals(listOf("p.A"), ResultCacheTrustResolution.resolve("  ", " ", setOf("p.A")))
    }

    @Test
    fun `entries are split on commas, trimmed, distinct and sorted`() {
        assertEquals(
            listOf("clock", "p.A", "random"),
            ResultCacheTrustResolution.resolve(" random, clock,p.A,clock", null, emptySet()),
        )
    }

    @Test
    fun `a group that cannot be trusted names the source and says to name the classes`() {
        for (group in listOf("duration", "Network", "container")) {
            val error = assertFailsWith<IllegalArgumentException> { ResultCacheTrustResolution.resolve(group, null, emptySet()) }
            assertTrue("Gradle property" in error.message.orEmpty())
            assertTrue("name the classes instead" in error.message.orEmpty())
        }
    }

    @Test
    fun `a pattern without a literal character is rejected`() {
        for (entry in listOf("*", "**", "*.*", "**.*", "*.**")) {
            val error = assertFailsWith<IllegalArgumentException> { ResultCacheTrustResolution.resolve(entry, null, emptySet()) }
            assertTrue("name the classes instead" in error.message.orEmpty())
        }
    }

    @Test
    fun `patterns with a literal character are accepted`() {
        assertEquals(
            listOf("com.acme.Clock", "gg.aquatic.*"),
            ResultCacheTrustResolution.resolve("gg.aquatic.*,com.acme.Clock", null, emptySet())
        )
    }

    @Test
    fun `an invalid entry names the environment variable`() {
        val error = assertFailsWith<IllegalArgumentException> {
            ResultCacheTrustResolution.resolve(null, "clock,a b\u0001", emptySet())
        }
        assertTrue("TEST_IMPACT_RESULT_CACHE_TRUST" in error.message.orEmpty())
        assertTrue('\u0001' !in error.message.orEmpty())
    }

    @Test
    fun `an invalid dsl entry names the testImpact block`() {
        val error = assertFailsWith<IllegalArgumentException> { ResultCacheTrustResolution.resolve(null, null, setOf("bad entry")) }
        assertTrue("testImpact block" in error.message.orEmpty())
    }

    @Test
    fun `too long an entry and too many entries are refused`() {
        assertFailsWith<IllegalArgumentException> { ResultCacheTrustResolution.resolve("p.${"A".repeat(600)}", null, emptySet()) }
        val many = (1..1001).map { "p.C$it" }
        assertFailsWith<IllegalArgumentException> { ResultCacheTrustResolution.resolve(many.joinToString(","), null, emptySet()) }
        assertEquals(1000, ResultCacheTrustResolution.resolve(many.take(1000).joinToString(","), null, emptySet()).size)
    }
}
