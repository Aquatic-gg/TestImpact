package gg.aquatic.testimpact.smoke

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Content of the jars the smoke universe is made of, entry by entry, so two builds compare by what a class loader would see. */
internal object SmokeJars {
    private val UNIVERSE_MODULES = mapOf("plain" to listOf("server", "testonly"), "dyn" to listOf("dyn", "testonly"))

    /** `module!entry` to the SHA-256 of the entry content, for every file entry of the project jars the [variant] smoke classpath holds. */
    fun entries(root: Path, variant: String): Map<String, String> {
        val result = sortedMapOf<String, String>()
        for (module in UNIVERSE_MODULES.getValue(variant)) {
            val libs = root.resolve("$module/build/libs")
            val jars = Files.list(libs).use { stream -> stream.filter { it.fileName.toString().endsWith(".jar") }.toList() }
            check(jars.size == 1) { "expected one jar in $libs, found ${jars.map { it.fileName }}" }
            ZipFile(jars.single().toFile()).use { zip ->
                for (entry in zip.entries()) {
                    if (entry.isDirectory) continue
                    val digest = MessageDigest.getInstance("SHA-256")
                    zip.getInputStream(entry).use { input -> digest.update(input.readAllBytes()) }
                    result["$module!${entry.name}"] = digest.digest().joinToString("") { "%02x".format(it) }
                }
            }
        }
        return result
    }

    /** The entries whose content differs between [before] and [after], added and removed ones included. */
    fun changed(before: Map<String, String>, after: Map<String, String>): List<String> =
        (before.keys + after.keys).filter { before[it] != after[it] }.sorted()

    /** The loaded-class name of a `module!pkg/Name.class` key, or null for an entry that is no class. */
    fun className(key: String): String? {
        val name = key.substringAfter('!')
        return if (name.endsWith(".class") && !name.startsWith("META-INF/")) name.removeSuffix(".class").replace('/', '.') else null
    }
}
