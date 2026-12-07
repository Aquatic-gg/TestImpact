package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.smoke.NestedJars.IMPLEMENTATION_ENTRY
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** Content of the jars the smoke universe is made of, entry by entry, so two builds compare by what a class loader would see. */
internal object SmokeJars {
    private val UNIVERSE_MODULES = mapOf(
        "plain" to listOf("server", "testonly"),
        "dyn" to listOf("dyn", "testonly"),
        "nested" to listOf("nestedplugin", "testonly"),
    )

    /**
     * `module!entry` to the SHA-256 of the entry content, for every file entry of the project jars the [variant] smoke classpath holds.
     * The nested implementation jar is no entry of its own: its entries are `module!META-INF/waves/implementation.jar!entry`, as a
     * class loader that opens it would see them.
     */
    fun entries(root: Path, variant: String): Map<String, String> {
        val result = sortedMapOf<String, String>()
        for (module in UNIVERSE_MODULES.getValue(variant)) {
            val libs = root.resolve("$module/build/libs")
            val jars = Files.list(libs).use { stream -> stream.filter { it.fileName.toString().endsWith(".jar") }.toList() }
            check(jars.size == 1) { "expected one jar in $libs, found ${jars.map { it.fileName }}" }
            ZipFile(jars.single().toFile()).use { zip ->
                for (entry in zip.entries()) {
                    if (entry.isDirectory) continue
                    if (entry.name == IMPLEMENTATION_ENTRY) {
                        val nested = zip.getInputStream(entry).use { it.readAllBytes() }
                        ZipInputStream(ByteArrayInputStream(nested)).use { inner ->
                            generateSequence { inner.nextEntry }.filterNot { it.isDirectory }.forEach { innerEntry ->
                                result["$module!${entry.name}!${innerEntry.name}"] = sha256(inner.readAllBytes())
                            }
                        }
                    } else {
                        result["$module!${entry.name}"] = sha256(zip.getInputStream(entry).use { it.readAllBytes() })
                    }
                }
            }
        }
        return result
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** The entries whose content differs between [before] and [after], added and removed ones included. */
    fun changed(before: Map<String, String>, after: Map<String, String>): List<String> =
        (before.keys + after.keys).filter { before[it] != after[it] }.sorted()

    /** The loaded-class name of a `module!pkg/Name.class` key (also of a nested one), or null for an entry that is no class. */
    fun className(key: String): String? {
        val name = key.substringAfterLast('!')
        return if (name.endsWith(".class") && !name.startsWith("META-INF/")) name.removeSuffix(".class").replace('/', '.') else null
    }
}
