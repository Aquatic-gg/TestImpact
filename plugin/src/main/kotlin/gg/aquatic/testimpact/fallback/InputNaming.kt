package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.change.DataFiles
import gg.aquatic.testimpact.change.internal.RepoPaths
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.FileSystemNotFoundException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Which data files the declared input files and the system property values of a Test task name. A test reads such a file
 * through a path the build hands it, so no string of the test classes names it.
 *
 * A file is named when a candidate equals it, is a directory above it, or sits next to it in the same `src/<set>/`
 * folder (a sibling, a deleted file, a file added after the configuration cache entry was stored). A candidate that
 * is the repository top or above it names everything; one outside the repository names nothing.
 *
 * Build values are untrusted: a value that is no path is dropped on its own, a glob names the directory before its
 * wildcard, and nothing is executed.
 *
 * @param top the top level of the repository
 * @param inputFiles absolute paths of the declared input files and directories
 * @param propertyValues the values of the system properties
 * @param workingDir where a relative value resolves, the working directory of the test JVM
 * @param unreadable true when the inputs could not be read, so every file counts as named
 */
internal class InputNaming(
    top: Path,
    inputFiles: Collection<String>,
    propertyValues: Collection<String>,
    workingDir: String,
    unreadable: Boolean,
) {
    private val everything: Boolean
    private val named: List<String>

    init {
        val paths = RepoPaths(top)
        val repo = absolute(top)
        var all = unreadable
        val found = LinkedHashSet<String>()
        for (candidate in candidates(inputFiles, propertyValues, workingDir, compiledArtifacts = false)) {
            val relative = paths.relativize(candidate)
            when {
                relative == null -> if (repo.startsWith(candidate)) all = true
                relative.isEmpty() -> all = true
                else -> found.add(relative)
            }
        }
        everything = all
        named = found.toList()
    }

    /** Whether the repo-relative [path] of a data file is named by an input or a property. */
    fun names(path: String): Boolean {
        if (everything) return true
        val file = path.replace('\\', '/')
        return named.any { candidate ->
            file == candidate || file.startsWith("$candidate/") || siblingOf(candidate, file)
        }
    }

    private fun siblingOf(candidate: String, file: String): Boolean {
        val parent = candidate.substringBeforeLast('/', "")
        return parent.isNotEmpty() && DataFiles.inSourceTree("$parent/x") && file.startsWith("$parent/")
    }

    private fun absolute(path: Path): Path = try {
        path.toRealPath()
    } catch (_: IOException) {
        path.toAbsolutePath().normalize()
    }

    companion object {
        private const val FILE_SCHEME = "file:"
        private val GLOB_CHARACTERS = charArrayOf('*', '?', '[', '{', '<', '>', '|', '"')
        private val SEPARATORS = charArrayOf('/', '\\')

        /**
         * Every absolute path the inputs and the values name, a relative value resolved against [workingDir], a list
         * value split into its entries and class files and archives included, for a judgement of where a path lies.
         * A value that is no path, or a relative one without an absolute working directory, is left out.
         */
        fun resolvedPaths(inputFiles: Collection<String>, propertyValues: Collection<String>, workingDir: String): List<String> =
            candidates(inputFiles, propertyValues, workingDir, compiledArtifacts = true).map { it.toString() }

        private fun candidates(
            inputFiles: Collection<String>,
            propertyValues: Collection<String>,
            workingDir: String,
            compiledArtifacts: Boolean,
        ): List<Path> {
            val base = if (workingDir.isBlank()) null else plain(workingDir)
            val wanted = { text: String -> compiledArtifacts || !isCompiledArtifact(text) }
            return (inputFiles.filter(wanted).map(::plain) + propertyValues.flatMap { pieces(it) }.filter(wanted).map(::parse))
                .mapNotNull { path -> path?.let { resolveAgainst(base, it) } }
        }

        private fun resolveAgainst(base: Path?, path: Path): Path? = when {
            path.isAbsolute -> path.normalize()
            base == null || !base.isAbsolute -> null
            else -> base.resolve(path).normalize()
        }

        /** The value as the pieces it may list: the whole value, and its parts at the path separator and at `,`. */
        private fun pieces(value: String): List<String> {
            val parts = value.split(File.pathSeparatorChar, ',')
            return (listOf(value) + parts).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        }

        /** A class file or archive of the classpath: it holds no data file, and checking it would touch the filesystem. */
        private fun isCompiledArtifact(text: String): Boolean =
            text.endsWith(".class", ignoreCase = true) || text.endsWith(".jar", ignoreCase = true)

        /**
         * The path of a property, argument or environment value [text]; declared input files and the working directory are
         * real paths and go through [plain], since a checkout may have `[` or `{` in its path. A glob names the directory before its first wildcard on every platform, so the files it
         * matches are named and the other values stay.
         */
        private fun parse(text: String): Path? =
            if (text.indexOfAny(GLOB_CHARACTERS) < 0) plain(text) else globDirectory(text)?.let(::plain)

        private fun globDirectory(text: String): String? {
            val wildcard = text.indexOfAny(GLOB_CHARACTERS)
            if (wildcard < 0) return null
            val prefix = text.substring(0, wildcard)
            val cut = prefix.lastIndexOfAny(SEPARATORS)
            return if (cut < 0) null else prefix.substring(0, cut)
        }

        private fun plain(text: String): Path? = try {
            if (text.startsWith(FILE_SCHEME)) Paths.get(URI(text)) else Paths.get(text)
        } catch (_: InvalidPathException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: URISyntaxException) {
            null
        } catch (_: FileSystemNotFoundException) {
            null
        }
    }
}
