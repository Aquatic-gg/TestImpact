package gg.aquatic.testimpact.durations

import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OrdererJarTest {

    @Test
    fun `the jar is extracted once per content and holds the orderer`() {
        val directory = Files.createTempDirectory("orderer")

        val first = OrdererJar.extract(directory)
        val stamp = Files.getLastModifiedTime(first)
        val second = OrdererJar.extract(directory)

        assertEquals(first, second)
        assertEquals(stamp, Files.getLastModifiedTime(second))
        assertTrue(first.fileName.toString().matches(Regex("testimpact-orderer-[0-9a-f]{8}\\.jar")), first.toString())
        ZipFile(first.toFile()).use { assertNotNull(it.getEntry("gg/aquatic/testimpact/orderer/TestImpactClassOrderer.class")) }
    }

    @Test
    fun `the file name is the one the jar is written under`() {
        val directory = Files.createTempDirectory("orderer").resolve("missing")

        val name = OrdererJar.fileName()

        assertFalse(Files.exists(directory))
        assertEquals(name, OrdererJar.extract(directory).fileName.toString())
    }

    @Test
    fun `a deleted jar is written again`() {
        val directory = Files.createTempDirectory("orderer")
        val jar = OrdererJar.extract(directory)

        Files.delete(jar)
        OrdererJar.extract(directory)

        assertTrue(Files.isRegularFile(jar))
    }

    @Test
    fun `a damaged copy is replaced`() {
        val directory = Files.createTempDirectory("orderer")
        val jar = OrdererJar.extract(directory)
        val good = Files.readAllBytes(jar)
        Files.write(jar, byteArrayOf(1, 2, 3))

        OrdererJar.extract(directory)

        assertTrue(good.contentEquals(Files.readAllBytes(jar)))
    }
}
