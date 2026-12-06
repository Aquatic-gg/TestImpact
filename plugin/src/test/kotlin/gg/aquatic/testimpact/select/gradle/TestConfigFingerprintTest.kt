package gg.aquatic.testimpact.select.gradle

import gg.aquatic.testimpact.durations.OrderClasses
import gg.aquatic.testimpact.durations.UserOrderer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class TestConfigFingerprintTest {
    private fun digest(
        properties: Map<String, Any?> = mapOf("a" to "1"),
        args: List<String> = listOf("-Xmx1g"),
        environment: Map<String, String> = mapOf("K" to "v"),
        providers: Int = 0,
    ) = TestConfigFingerprint.digest(properties, args, environment, providers)

    @Test
    fun `the same configuration gives the same digest whatever the order of its entries`() {
        assertEquals(
            digest(properties = linkedMapOf("a" to "1", "b" to "2"), environment = linkedMapOf("X" to "1", "Y" to "2")),
            digest(properties = linkedMapOf("b" to "2", "a" to "1"), environment = linkedMapOf("Y" to "2", "X" to "1")),
        )
    }

    @Test
    fun `every part of the configuration changes the digest`() {
        val base = digest()
        assertNotEquals(base, digest(properties = mapOf("a" to "2")))
        assertNotEquals(base, digest(args = listOf("-Xmx2g")))
        assertNotEquals(base, digest(environment = mapOf("K" to "w")))
        assertNotEquals(base, digest(providers = 1))
    }

    @Test
    fun `the properties the plugin sets for the class order do not change the digest`() {
        assertEquals(
            digest(),
            digest(properties = mapOf("a" to "1", UserOrderer.PROPERTY to "x", OrderClasses.ORDER_FILE_PROPERTY to "/tmp/f")),
        )
    }
}
