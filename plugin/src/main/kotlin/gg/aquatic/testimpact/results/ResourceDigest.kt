package gg.aquatic.testimpact.results

import java.io.IOException
import java.io.InputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.HexFormat
import java.util.TreeMap
import java.util.zip.ZipFile

/**
 * One digest of every file that is not a class file under the scanned roots (directories and jars): relative name
 * and content, sorted by name, independent of where the roots live. It is coarse on purpose, since a resource edit
 * then only lowers the hit rate. The result is null when a root cannot be read completely or holds a link, so the
 * task is not cacheable.
 */
internal object ResourceDigest {
    private const val BUFFER = 64 * 1024
    private const val CLASS_SUFFIX = ".class"

    fun of(roots: List<Path>): String? = try {
        val writer = DigestWriter().int(roots.size)
        for (root in roots) {
            val entries = when {
                Files.notExists(root) -> emptyMap()
                Files.isDirectory(root) -> directoryEntries(root) ?: return null
                else -> jarEntries(root)
            }
            writer.int(entries.size)
            for ((name, digest) in entries) writer.text(name).text(digest)
        }
        HexFormat.of().formatHex(writer.finish())
    } catch (e: IOException) {
        null
    } catch (e: RuntimeException) {
        null
    }

    private fun directoryEntries(root: Path): Map<String, String>? {
        val real = root.toRealPath()
        val found = TreeMap<String, String>()
        var refused = false
        Files.walkFileTree(real, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (dir != real && isLink(dir)) {
                    refused = true
                    return FileVisitResult.TERMINATE
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isSymbolicLink || attrs.isOther) {
                    refused = true
                    return FileVisitResult.TERMINATE
                }
                val name = real.relativize(file).joinToString("/")
                if (attrs.isRegularFile && !name.endsWith(CLASS_SUFFIX)) {
                    found[name] = Files.newInputStream(file).use(::contentOf)
                }
                return FileVisitResult.CONTINUE
            }
        })
        return if (refused) null else found
    }

    private fun jarEntries(jar: Path): Map<String, String> {
        val found = TreeMap<String, String>()
        ZipFile(jar.toFile()).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory || entry.name.endsWith(CLASS_SUFFIX)) continue
                found[entry.name] = zip.getInputStream(entry).use(::contentOf)
            }
        }
        return found
    }

    private fun isLink(path: Path): Boolean {
        val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        return attributes.isSymbolicLink || attributes.isOther
    }

    private fun contentOf(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return HexFormat.of().formatHex(digest.digest())
    }
}
