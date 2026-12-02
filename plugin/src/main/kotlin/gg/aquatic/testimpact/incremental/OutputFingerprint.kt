package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile

/**
 * Fingerprints the compiled output of changed files in the class roots of a task, so a source that was edited after the
 * last compile, or that compiled to something else, differs from a snapshot even when its own bytes match.
 *
 * The roots are directories or jars. A package directory is listed once and a jar is opened once per instance; close
 * the instance when done.
 */
internal class OutputFingerprint(private val roots: List<Path>) : AutoCloseable {
    private val listings = HashMap<Path, List<String>>()
    private val jars = HashMap<Path, ZipFile?>()
    private val jarNames = HashMap<Path, Map<String, List<String>>>()

    /**
     * @return [NONE] for a file that is neither a source nor a resource, [OPAQUE] when an output cannot be read,
     * otherwise a SHA-256 hex digest over the sorted output names and the hashes of their bytes. Never throws.
     */
    fun of(file: ChangedFile): String {
        val sides = listOfNotNull(file.before, file.after)
        return try {
            when {
                sides.any { it.kind == FileKind.SOURCE } -> digest(sourceOutputs(file))
                sides.any { it.kind == FileKind.RESOURCE } -> digest(resourceOutputs(sides.mapNotNull { it.resourcePath }.distinct()))
                else -> NONE
            }
        } catch (_: IOException) {
            OPAQUE
        } catch (_: RuntimeException) {
            OPAQUE
        }
    }

    override fun close() {
        for (zip in jars.values) {
            try {
                zip?.close()
            } catch (_: IOException) {
                // a jar that cannot be closed has nothing left to lose
            }
        }
        jars.clear()
    }

    private fun sourceOutputs(file: ChangedFile): List<Pair<Path, String>> {
        val found = ArrayList<Pair<Path, String>>()
        for (name in file.reachedClasses) {
            val slash = name.replace('.', '/')
            val directory = slash.substringBeforeLast('/', "")
            val simple = slash.substringAfterLast('/')
            for (root in roots) {
                for (entry in namesIn(root, directory)) {
                    val leaf = entry.substringAfterLast('/')
                    if (leaf == "$simple.class" || (leaf.startsWith("$simple$") && leaf.endsWith(".class"))) found.add(root to entry)
                }
            }
        }
        return found
    }

    private fun resourceOutputs(resourcePaths: List<String>): List<Pair<Path, String>> {
        val found = ArrayList<Pair<Path, String>>()
        for (resource in resourcePaths) {
            val directory = resource.substringBeforeLast('/', "")
            for (root in roots) {
                if (resource in namesIn(root, directory)) found.add(root to resource)
            }
        }
        return found
    }

    private fun digest(outputs: List<Pair<Path, String>>): String {
        val lines = outputs.map { (root, name) -> name + "\t" + ContentHash.sha256(bytes(root, name)) }.sorted()
        return ContentHash.sha256(lines.joinToString("\n"))
    }

    private fun namesIn(root: Path, directory: String): List<String> {
        if (Files.isDirectory(root)) {
            return listings.getOrPut(root.resolve(directory)) {
                val dir = root.resolve(directory)
                if (!Files.isDirectory(dir)) return@getOrPut emptyList()
                Files.list(dir).use { stream ->
                    stream.filter { Files.isRegularFile(it) }
                        .map { if (directory.isEmpty()) it.fileName.toString() else directory + "/" + it.fileName }
                        .toList()
                }
            }
        }
        return jarNames.getOrPut(root) {
            val zip = jar(root) ?: return@getOrPut emptyMap()
            zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
                .groupBy { it.substringBeforeLast('/', "") }
        }[directory].orEmpty()
    }

    private fun bytes(root: Path, name: String): ByteArray {
        if (Files.isDirectory(root)) return Files.readAllBytes(root.resolve(name))
        val zip = jar(root) ?: throw IOException("jar is not readable")
        val entry = zip.getEntry(name) ?: throw IOException("jar entry is gone")
        return zip.getInputStream(entry).use { it.readAllBytes() }
    }

    private fun jar(root: Path): ZipFile? = jars.getOrPut(root) {
        if (Files.isRegularFile(root)) ZipFile(root.toFile()) else null
    }

    companion object {
        /** The file produces no compiled output. */
        const val NONE: String = "-"

        /** An output could not be read; never equal to anything. */
        const val OPAQUE: String = ContentHash.OPAQUE
    }
}
