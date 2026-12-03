package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.incremental.ContentHash
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Finds the git directory that all worktrees of one repository share, by reading `.git`, `gitdir:` and `commondir`
 * files. No git process runs, so it is cheap and works for a directory the plugin never asked git about.
 */
internal object GitCommonDir {
    private const val MAX_FILE_BYTES = 4096
    private const val GITDIR_PREFIX = "gitdir:"
    private const val MAX_DEPTH = 64

    /** @return the canonical common git directory of the repository around [start], or null when there is none. Never throws. */
    fun find(start: Path): Path? = try {
        findOrNull(start.toAbsolutePath().normalize())
    } catch (_: IOException) {
        null
    } catch (_: InvalidPathException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    /** The id of the repository whose common git directory is [commonDir]: the SHA-256 of its canonical path. */
    fun repoId(commonDir: Path): String = ContentHash.sha256(commonDir.toRealPath().toString().replace('\\', '/'))

    private fun findOrNull(start: Path): Path? {
        var directory: Path? = start
        var depth = 0
        while (directory != null && depth++ < MAX_DEPTH) {
            val dotGit = directory.resolve(".git")
            when {
                Files.isDirectory(dotGit) -> return dotGit.toRealPath()
                Files.isRegularFile(dotGit) -> return commonOfFile(dotGit)
            }
            directory = directory.parent
        }
        return null
    }

    private fun commonOfFile(dotGit: Path): Path? {
        val line = readSmall(dotGit)?.lineSequence()?.firstOrNull()?.trim() ?: return null
        if (!line.startsWith(GITDIR_PREFIX)) return null
        val gitDir = dotGit.parent.resolve(line.removePrefix(GITDIR_PREFIX).trim()).normalize()
        if (!Files.isDirectory(gitDir)) return null
        val common = readSmall(gitDir.resolve("commondir"))?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val resolved = if (common == null) gitDir else gitDir.resolve(common).normalize()
        return resolved.takeIf { Files.isDirectory(it) }?.toRealPath()
    }

    private fun readSmall(file: Path): String? {
        if (!Files.isRegularFile(file)) return null
        val bytes = Files.newInputStream(file).use { it.readNBytes(MAX_FILE_BYTES + 1) }
        if (bytes.size > MAX_FILE_BYTES) return null
        return String(bytes, StandardCharsets.UTF_8)
    }
}
