package gg.aquatic.testimpact.incremental

import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Hashes the current content of files of one repository worktree, byte for byte, so a line-ending rewrite counts as a
 * change. A file that cannot be hashed safely is [OPAQUE]; an opaque value never compares equal to anything.
 *
 * @param root top level of the worktree; nothing outside it is read.
 * @param maxBytes largest file that is hashed.
 */
internal class ContentHash(root: Path, private val maxBytes: Long = MAX_BYTES) {
    private val rootReal: Path? = try {
        root.toRealPath()
    } catch (_: IOException) {
        null
    }

    /** @return a SHA-256 hex digest, [ABSENT] for a missing file or [OPAQUE]. Never throws. */
    fun of(path: String): String {
        val real = rootReal ?: return OPAQUE
        return try {
            val file = real.resolve(path)
            when {
                !Files.exists(file, LinkOption.NOFOLLOW_LINKS) -> ABSENT
                Files.isSymbolicLink(file) -> link(real, file)
                else -> regular(real, file)
            }
        } catch (_: IOException) {
            OPAQUE
        } catch (_: InvalidPathException) {
            OPAQUE
        } catch (_: SecurityException) {
            OPAQUE
        }
    }

    private fun link(real: Path, link: Path): String {
        val parent = link.parent.toRealPath()
        val target = Files.readSymbolicLink(link)
        val resolved = parent.resolve(target).normalize()
        if (!parent.startsWith(real) || !resolved.startsWith(real)) return OPAQUE
        return sha256("symlink:$target")
    }

    private fun regular(real: Path, file: Path): String {
        val resolved = file.toRealPath()
        if (!resolved.startsWith(real) || !Files.isRegularFile(resolved)) return OPAQUE
        if (Files.size(resolved) > maxBytes) return OPAQUE
        val digest = MessageDigest.getInstance(ALGORITHM)
        Files.newInputStream(resolved).use { input ->
            val buffer = ByteArray(BUFFER)
            var remaining = maxBytes + 1
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) break
                digest.update(buffer, 0, read)
                remaining -= read
            }
            if (remaining <= 0) return OPAQUE
        }
        return hex(digest.digest())
    }

    companion object {
        /** The file does not exist in the worktree: it was deleted. */
        const val ABSENT: String = "absent"

        /** The content could not be hashed safely: a directory, a submodule, an unreadable file, a link out of the tree or a file over the limit. */
        const val OPAQUE: String = "opaque"

        const val MAX_BYTES: Long = 64L * 1024 * 1024

        private const val ALGORITHM = "SHA-256"
        private const val BUFFER = 64 * 1024

        /** The SHA-256 of [text] as UTF-8, lower-case hex. */
        fun sha256(text: String): String = hex(MessageDigest.getInstance(ALGORITHM).digest(text.toByteArray(Charsets.UTF_8)))

        /** The SHA-256 of [bytes], lower-case hex. */
        fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance(ALGORITHM).digest(bytes))

        private fun hex(bytes: ByteArray): String {
            val out = StringBuilder(bytes.size * 2)
            for (b in bytes) out.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16)).append(Character.forDigit(b.toInt() and 0xF, 16))
            return out.toString()
        }
    }
}
