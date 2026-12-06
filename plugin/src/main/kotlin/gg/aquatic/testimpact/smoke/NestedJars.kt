package gg.aquatic.testimpact.smoke

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipFile

/**
 * Expands the implementation jar a Waves plugin jar carries at [IMPLEMENTATION_ENTRY] into a file of its own, so the
 * scanners read it as one more element of the smoke universe. One level only: a jar inside the nested jar stays an
 * entry of it. The copy is bounded, so an entry that inflates beyond [MAX_BYTES] is a problem, never a read to the end.
 */
internal object NestedJars {
    const val IMPLEMENTATION_ENTRY: String = "META-INF/waves/implementation.jar"
    const val MAX_BYTES: Long = 256L * 1024 * 1024

    private const val SUBDIRECTORY = "nested"
    private const val SUFFIX = ".jar"
    private const val BUFFER = 64 * 1024

    /**
     * Each regular file of [universe] holding the entry is followed by `<dir>/nested/<sha256>.jar`; a directory or a
     * jar without the entry stays as it is. The file is named after its content, so a changed jar is a new element
     * and an unchanged one is reused as it is; other jars of that folder are removed afterwards.
     */
    fun expand(universe: List<Path>, dir: Path): NestedUniverse {
        val elements = ArrayList<Path>()
        val nestedIn = LinkedHashMap<Path, Path>()
        val problems = ArrayList<String>()
        val target = dir.resolve(SUBDIRECTORY)
        val kept = HashSet<Path>()
        for (element in universe) {
            elements.add(element)
            if (!Files.isRegularFile(element)) continue
            val nested = try {
                extract(element, target)
            } catch (e: IOException) {
                problems.add("$element!/$IMPLEMENTATION_ENTRY cannot be read: ${e.message ?: e.javaClass.simpleName}")
                continue
            } ?: continue
            when (nested) {
                is Extracted.Failed -> problems.add("$element!/$IMPLEMENTATION_ENTRY ${nested.message}")
                is Extracted.Jar -> {
                    kept.add(nested.path)
                    if (nested.path !in nestedIn) {
                        nestedIn[nested.path] = element
                        elements.add(nested.path)
                    }
                }
            }
        }
        prune(target, kept)
        return NestedUniverse(elements, nestedIn, problems)
    }

    private sealed interface Extracted {
        class Jar(val path: Path) : Extracted

        class Failed(val message: String) : Extracted
    }

    private fun extract(outer: Path, target: Path): Extracted? = ZipFile(outer.toFile()).use { zip ->
        val entry = zip.getEntry(IMPLEMENTATION_ENTRY) ?: return null
        if (entry.isDirectory) return Extracted.Failed("is a directory")
        if (entry.compressedSize > MAX_BYTES || entry.size > MAX_BYTES) return Extracted.Failed("is larger than $MAX_BYTES bytes")
        Files.createDirectories(target)
        val part = Files.createTempFile(target, "expand", ".part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            zip.getInputStream(entry).use { input ->
                Files.newOutputStream(part).use { output ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_BYTES) return Extracted.Failed("is larger than $MAX_BYTES bytes")
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            val file = target.resolve(HexFormat.of().formatHex(digest.digest()) + SUFFIX)
            if (!Files.exists(file)) {
                try {
                    Files.move(part, file, StandardCopyOption.ATOMIC_MOVE)
                } catch (e: IOException) {
                    if (!Files.exists(file)) throw e
                }
            }
            if (!readable(file)) {
                runCatching { Files.deleteIfExists(file) }
                return Extracted.Failed("is not a readable jar")
            }
            Extracted.Jar(file)
        } finally {
            runCatching { Files.deleteIfExists(part) }
        }
    }

    private fun readable(file: Path): Boolean = try {
        ZipFile(file.toFile()).use { true }
    } catch (e: IOException) {
        false
    }

    private fun prune(target: Path, kept: Set<Path>) {
        if (!Files.isDirectory(target)) return
        try {
            Files.newDirectoryStream(target, "*$SUFFIX").use { stale ->
                for (file in stale) {
                    if (file !in kept) runCatching { Files.deleteIfExists(file) }
                }
            }
        } catch (e: IOException) {
            return
        }
    }
}
