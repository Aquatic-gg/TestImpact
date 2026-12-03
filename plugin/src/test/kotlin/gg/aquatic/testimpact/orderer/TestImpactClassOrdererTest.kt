package gg.aquatic.testimpact.orderer

import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.ClassDescriptor
import org.junit.jupiter.api.ClassOrdererContext

class TestImpactClassOrdererTest {
    class Alpha
    class Beta
    class Gamma
    class Delta

    private fun descriptor(type: Class<*>): ClassDescriptor =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ClassDescriptor::class.java)) { _, method, _ ->
            if (method.name == "getTestClass") type else throw UnsupportedOperationException(method.name)
        } as ClassDescriptor

    private fun order(location: String?, vararg types: Class<*>): List<String> {
        val descriptors = types.map { descriptor(it) }.toMutableList()
        val context = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ClassOrdererContext::class.java)) { _, method, _ ->
            when (method.name) {
                "getClassDescriptors" -> descriptors
                "getConfigurationParameter" -> Optional.ofNullable(location)
                else -> throw UnsupportedOperationException(method.name)
            }
        } as ClassOrdererContext
        TestImpactClassOrderer().orderClasses(context)
        return descriptors.map { it.testClass.simpleName }
    }

    private fun file(text: String): Path {
        val file = createTempDirectory("orderer").resolve("order.txt")
        file.writeText(text)
        return file
    }

    @Test
    fun `listed classes follow the file and unlisted ones keep their order after them`() {
        val file = file("${Gamma::class.java.name}\n${Alpha::class.java.name}\n")

        assertEquals(listOf("Gamma", "Alpha", "Beta", "Delta"), order(file.toString(), Alpha::class.java, Beta::class.java, Gamma::class.java, Delta::class.java))
    }

    @Test
    fun `a missing file or parameter leaves the order untouched`() {
        val missing = Files.createTempDirectory("orderer").resolve("none.txt").toString()

        assertEquals(listOf("Beta", "Alpha"), order(missing, Beta::class.java, Alpha::class.java))
        assertEquals(listOf("Beta", "Alpha"), order(null, Beta::class.java, Alpha::class.java))
    }

    @Test
    fun `garbage and unreadable content leave the order untouched`() {
        val binary = Files.createTempDirectory("orderer").resolve("binary.txt")
        Files.write(binary, byteArrayOf(-1, -2, -3, 10, -128))

        assertEquals(listOf("Beta", "Alpha"), order(file("not a class\n\n  \n").toString(), Beta::class.java, Alpha::class.java))
        assertEquals(listOf("Beta", "Alpha"), order(binary.toString(), Beta::class.java, Alpha::class.java))
        assertEquals(listOf("Beta", "Alpha"), order(Files.createTempDirectory("orderer").toString(), Beta::class.java, Alpha::class.java))
    }
}
