package harness

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import testonly.Helper

class SmokeTest {

    @Test
    fun `the plugin enables and loads the classes its descriptor names`() {
        val jar = Path.of(requireNotNull(System.getProperty("smoke.jar")) { "smoke.jar is not set" })
        val out = Path.of(requireNotNull(System.getProperty("smoke.out")) { "smoke.out is not set" })
        val variant = System.getProperty("smoke.variant", "plain")
        val descriptor = descriptor(jar)
        val loaded = sortedSetOf<String>()

        RecordingLoader(jar, loaded).use { loader ->
            val main = loader.loadClass(descriptor.getValue("main")).getDeclaredConstructor().newInstance()
            assertEquals(if (variant == "dyn") "dyn:hidden" else PLAIN_OUTPUT, main.javaClass.getMethod("enable").invoke(main))
            for (name in descriptor["modules"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                val module = loader.loadClass(name).getDeclaredConstructor().newInstance()
                assertEquals(MODULE_OUTPUT, module.javaClass.getMethod("run").invoke(module))
            }
        }

        assertTrue(loaded.isNotEmpty(), "the smoke run loaded nothing from $jar")
        Files.createDirectories(out.parent)
        Files.write(out, Helper.sorted(loaded))
    }

    private fun descriptor(jar: Path): Map<String, String> = JarFile(jar.toFile()).use { file ->
        val entry = requireNotNull(file.getJarEntry("plugin.yml")) { "$jar has no plugin.yml" }
        file.getInputStream(entry).bufferedReader().readLines()
            .mapNotNull { LINE.matchEntire(it) }
            .associate { it.groupValues[1] to it.groupValues[2].trim() }
    }

    private companion object {
        const val PLAIN_OUTPUT = "server:[39|hello anon|inner:server|nested|annotated:smoke|n=3]"
        const val MODULE_OUTPUT = "extra:[mod]"
        val LINE = Regex("^([A-Za-z-]+):\\s*(.*)$")
    }
}
