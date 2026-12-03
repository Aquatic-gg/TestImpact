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
    fun `the classpath entry names the jar without writing it`() {
        val directory = Files.createTempDirectory("orderer").resolve("missing")

        val entry = OrdererJar.entries(directory).single()

        assertFalse(Files.exists(directory))
        assertEquals(OrdererJar.extract(directory).toFile(), entry)
    }

    @Test
    fun `a jar deleted after the entry was named is written again`() {
        val directory = Files.createTempDirectory("orderer")
        val entry = OrdererJar.entries(directory).single()

        OrdererJar.extract(directory)
        Files.delete(entry.toPath())
        OrdererJar.extract(directory)

        assertTrue(entry.isFile)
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
