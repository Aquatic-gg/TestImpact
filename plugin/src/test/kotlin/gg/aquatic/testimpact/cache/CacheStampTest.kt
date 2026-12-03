package gg.aquatic.testimpact.cache

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

internal class CacheStampTest {
    @Test
    fun `a snapshot version is named by its build`() {
        assertEquals("0.1.0-SNAPSHOT+12-34", CacheStamp.named("0.1.0-SNAPSHOT") { "12-34" })
        assertNotEquals(CacheStamp.named("0.1.0-SNAPSHOT") { "a" }, CacheStamp.named("0.1.0-SNAPSHOT") { "b" })
    }

    @Test
    fun `a release version is its own name and reads no build`() {
        assertEquals("1.2.0", CacheStamp.named("1.2.0") { error("a release has no build to read") })
    }

    @Test
    fun `the running plugin has a stamp`() {
        assertEquals(CacheStamp.current.pluginVersion, CacheStamp.current.pluginVersion)
        assertNotEquals("", CacheStamp.current.pluginVersion)
    }
}
