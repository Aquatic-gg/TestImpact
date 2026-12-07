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
    private const val PART_PREFIX = "expand"
    private const val PART_SUFFIX = ".part"
    private const val BUFFER = 64 * 1024

    /**
     * Each regular file of [universe] holding the entry is followed by `<dir>/nested/<id>.jar`, `<id>` stable for that
     * file; a directory or a jar without the entry stays as it is. An unchanged expansion is left as it is, a changed
     * one replaces the file (or, when the platform refuses that, goes to `<id>-<sha256>.jar`); other files of that
     * folder, stale parts included, are removed afterwards.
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
        val part = Files.createTempFile(target, PART_PREFIX, PART_SUFFIX)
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
            val file = place(part, target, stableName(outer), HexFormat.of().formatHex(digest.digest()))
            if (!readable(file)) {
                runCatching { Files.deleteIfExists(file) }
                return Extracted.Failed("is not a readable jar")
            }
            Extracted.Jar(file)
        } finally {
            runCatching { Files.deleteIfExists(part) }
        }
    }

    /** The file name of the expansion of [outer]: the same for every run, so a reader that caches by path keeps its entry. */
    internal fun stableName(outer: Path): String {
        val key = MessageDigest.getInstance("SHA-256").digest(outer.toAbsolutePath().normalize().toString().toByteArray())
        return HexFormat.of().formatHex(key, 0, 16)
    }

    /**
     * The stable file keeps its place when its content is the same and is replaced atomically when it differs. A
     * replace the platform refuses (a file held open on Windows) leaves the old file and uses a file named after the
     * content next to it, which is reused when it is already there.
     */
    private fun place(part: Path, target: Path, stable: String, content: String): Path {
        val file = target.resolve(stable + SUFFIX)
        if (Files.isRegularFile(file) && Files.mismatch(part, file) == -1L) return file
        try {
            Files.move(part, file, StandardCopyOption.ATOMIC_MOVE)
            return file
        } catch (e: IOException) {
            val named = target.resolve("$stable-$content$SUFFIX")
            if (Files.exists(named)) return named
            try {
                Files.move(part, named, StandardCopyOption.ATOMIC_MOVE)
            } catch (second: IOException) {
                if (!Files.exists(named)) {
                    second.addSuppressed(e)
                    throw second
                }
            }
            return named
        }
    }

    private fun readable(file: Path): Boolean = try {
        ZipFile(file.toFile()).use { true }
    } catch (e: IOException) {
        false
    }

    private fun prune(target: Path, kept: Set<Path>) {
        if (!Files.isDirectory(target)) return
        for (pattern in listOf("*$SUFFIX", "$PART_PREFIX*$PART_SUFFIX")) {
            try {
                Files.newDirectoryStream(target, pattern).use { stale ->
                    for (file in stale) {
                        if (file !in kept) runCatching { Files.deleteIfExists(file) }
                    }
                }
            } catch (e: IOException) {
                return
            }
        }
    }
}
