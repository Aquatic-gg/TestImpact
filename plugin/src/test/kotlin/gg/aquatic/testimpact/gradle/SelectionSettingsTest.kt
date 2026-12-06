package gg.aquatic.testimpact.gradle

import gg.aquatic.testimpact.gradle.internal.SelectionSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SelectionSettingsTest {

    private fun settings(
        baseRef: String? = null,
        percent: Int = 60,
        minClasses: Int = 12,
        packages: List<String> = emptyList(),
        alwaysRun: List<String> = emptyList(),
        incremental: Boolean = false,
    ) = SelectionSettings.of(baseRef, percent, minClasses, packages, alwaysRun, incremental)

    private fun problem(block: () -> Unit): String =
        assertFailsWith<IllegalArgumentException>(block = block).message.orEmpty()

    @Test
    fun `defaults are accepted`() {
        val value = settings()

        assertNull(value.baseRef)
        assertEquals(60, value.wideChangePercent)
        assertEquals(12, value.wideChangeMinClasses)
    }

    @Test
    fun `incremental defaults to off and is carried`() {
        assertFalse(settings().incremental)
        assertTrue(settings(incremental = true).incremental)
    }

    @Test
    fun `resultCache defaults to off, is carried and stays out of the fingerprint`() {
        assertFalse(settings().resultCache)
        assertTrue(SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), resultCache = true).resultCache)
        assertEquals(
            settings().settingsFingerprint(),
            SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), resultCache = true).settingsFingerprint(),
        )
    }

    @Test
    fun `the fingerprint ignores order, the base ref and incremental but not the rules`() {
        val base = settings(packages = listOf("a.b", "c.d"), alwaysRun = listOf("*A", "*B")).settingsFingerprint()

        assertEquals(
            base,
            settings(
                baseRef = "origin/main", packages = listOf("c.d", "a.b"), alwaysRun = listOf("*B", "*A"), incremental = true,
            ).settingsFingerprint(),
        )
        assertNotEquals(base, settings(packages = listOf("a.b"), alwaysRun = listOf("*A", "*B")).settingsFingerprint())
        assertNotEquals(base, settings(packages = listOf("a.b", "c.d"), alwaysRun = listOf("*A")).settingsFingerprint())
        assertNotEquals(base, settings(percent = 50, packages = listOf("a.b", "c.d"), alwaysRun = listOf("*A", "*B")).settingsFingerprint())
        assertNotEquals(base, settings(minClasses = 3, packages = listOf("a.b", "c.d"), alwaysRun = listOf("*A", "*B")).settingsFingerprint())
    }

    @Test
    fun `broad rules default to none and are carried`() {
        assertEquals(emptySet(), settings().broadRules)
        val value = SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), false, listOf("unknown-file-type", "wide-change"))
        assertEquals(setOf("unknown-file-type", "wide-change"), value.broadRules)
        assertTrue(value.isBroad(gg.aquatic.testimpact.fallback.FullRunRule.UNKNOWN_FILE_TYPE))
        assertFalse(value.isBroad(gg.aquatic.testimpact.fallback.FullRunRule.BUILD_LOGIC))
    }

    @Test
    fun `an unknown broad rule is rejected and the valid ids are named`() {
        for (id in listOf("resource-change", "toolchain-change", "dependency-change")) {
            val message = problem { SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), false, listOf(id)) }
            assertTrue(message.contains("broadRules"), message)
            assertTrue(message.contains("'$id'"), message)
            assertTrue(message.endsWith("expected unknown-file-type, wide-change, build-logic"), message)
        }
    }

    @Test
    fun `build-logic is a valid broad rule`() {
        val value = SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), false, listOf("build-logic"))
        assertTrue(value.isBroad(gg.aquatic.testimpact.fallback.FullRunRule.BUILD_LOGIC))
        assertFalse(value.isBroad(gg.aquatic.testimpact.fallback.FullRunRule.UNKNOWN_FILE_TYPE))
    }

    @Test
    fun `the fingerprint changes with the broad rules only when there are some`() {
        val base = settings().settingsFingerprint()
        assertEquals(base, SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), false, emptyList()).settingsFingerprint())
        val broad = SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), false, listOf("unknown-file-type"))
        assertNotEquals(base, broad.settingsFingerprint())
        val reordered = SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), false, listOf("wide-change", "unknown-file-type"))
        val sorted = SelectionSettings.of(null, 60, 12, emptyList(), emptyList(), false, listOf("unknown-file-type", "wide-change"))
        assertEquals(sorted.settingsFingerprint(), reordered.settingsFingerprint())
    }

    @Test
    fun `a normal ref is accepted and an empty one means absent`() {
        assertEquals("origin/main", settings(baseRef = "origin/main").baseRef)
        assertNull(settings(baseRef = "").baseRef)
    }

    @Test
    fun `boundary values are accepted`() {
        settings(baseRef = "a".repeat(255), percent = 1, minClasses = 0)
        settings(percent = 100, minClasses = 1_000_000)
    }

    @Test
    fun `a ref starting with a dash is rejected`() {
        assertTrue(problem { settings(baseRef = "-x") }.contains("baseRef"))
    }

    @Test
    fun `a ref with whitespace or control characters is rejected`() {
        assertTrue(problem { settings(baseRef = "a b") }.contains("baseRef"))
        assertTrue(problem { settings(baseRef = "a\u0000b") }.contains("baseRef"))
        assertTrue(problem { settings(baseRef = "a\nb") }.contains("baseRef"))
    }

    @Test
    fun `a ref of 256 characters is rejected`() {
        assertTrue(problem { settings(baseRef = "a".repeat(256)) }.contains("256"))
    }

    @Test
    fun `a ref with dots at an edge is rejected`() {
        assertTrue(problem { settings(baseRef = "..main") }.contains("baseRef"))
        assertTrue(problem { settings(baseRef = "main..") }.contains("baseRef"))
    }

    @Test
    fun `percent outside 1 to 100 is rejected`() {
        assertTrue(problem { settings(percent = 0) }.contains("wideChangePercent"))
        assertTrue(problem { settings(percent = 101) }.contains("wideChangePercent"))
    }

    @Test
    fun `min classes outside its range is rejected`() {
        assertTrue(problem { settings(minClasses = -1) }.contains("wideChangeMinClasses"))
        assertTrue(problem { settings(minClasses = 1_000_001) }.contains("wideChangeMinClasses"))
    }

    @Test
    fun `seed rule errors are merged with the other problems in one message`() {
        val message = problem { settings(baseRef = "-x", percent = 0, packages = listOf("1bad"), alwaysRun = listOf("a b")) }

        assertTrue(message.contains("baseRef"), message)
        assertTrue(message.contains("wideChangePercent"), message)
        assertTrue(message.contains("dynamicPackages"), message)
        assertTrue(message.contains("alwaysRun"), message)
    }

    @Test
    fun `valid rules are kept`() {
        val value = settings(packages = listOf("com.example"), alwaysRun = listOf("*SmokeTest"))

        assertEquals(listOf("com.example"), value.rules.dynamicPackages)
        assertEquals(listOf("a.SmokeTest"), value.rules.alwaysRun(listOf("a.SmokeTest", "a.Other")))
    }
}
