package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.fallback.LogicSources
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Reads the build logic of a build from the worktree for [LogicSources]: the scripts and the Kotlin, Java and Groovy
 * sources below `buildSrc`, `build-logic` and `gradle`, and below every build the settings script includes by a
 * constant path inside the repository. The settings scripts are read only to find those builds and to check that a
 * nested build includes nothing outside the directories read; their text is not kept. A plugin that comes as a binary, or from a build outside the repository, has no text to read and is left out. Never throws: what
 * cannot be read in full (an unreadable file, an included build whose path is computed or, for a nested build, lies
 * outside the directories read, more than [MAX_FILES] files or [MAX_BYTES] of text) gives sources without texts.
 */
internal object BuildLogicReader {
    private val LOGIC_DIRECTORIES = listOf("buildSrc", "build-logic", "gradle")
    private val SETTINGS = listOf("settings.gradle.kts", "settings.gradle")
    private val EXTENSIONS = setOf("gradle", "kts", "kt", "java", "groovy")
    private val SKIPPED = setOf("build", "out", "node_modules")
    private const val SOURCES = "src"
    private const val SCRIPT_DIRECTORY = "gradle"
    private val INCLUDE = Regex("""\bincludeBuild\b""")
    private val INCLUDE_LITERAL = Regex("""\bincludeBuild\s*\(?\s*(["'])([^"'$\\\r\n]+)\1""")
    private const val MAX_FILES = 2000
    private const val MAX_FILE_BYTES = 512 * 1024
    private const val MAX_BYTES = 16L * 1024 * 1024

    /** Signals from inside the file walk that the sources cannot be read in full. */
    private class Unreadable : IOException()

    /**
     * @param top the top level of the repository.
     * @param rootDir repo-relative root directory of the build, `""` for the top level.
     */
    fun read(top: Path, rootDir: String): LogicSources {
        val root = top.resolve(rootDir).normalize()
        val settings = LinkedHashMap<String, String>()
        val directories = LinkedHashSet<String>()
        try {
            for (name in SETTINGS) {
                val file = root.resolve(name)
                if (Files.isRegularFile(file)) settings[top.relativize(file).joinToString("/")] = text(file)
            }
            val included = settings.values.flatMap(::included)
            for (directory in LOGIC_DIRECTORIES + included) {
                val path = root.resolve(directory).normalize()
                if (path.startsWith(top) && path != top) directories += top.relativize(path).joinToString("/")
            }
            val read = directories.map { top.resolve(it) }
            val texts = LinkedHashMap<String, String>()
            var bytes = 0L
            for (directory in directories) {
                val start = top.resolve(directory)
                if (!Files.isDirectory(start)) continue
                Files.walkFileTree(start, object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (dir == start) return FileVisitResult.CONTINUE
                        val name = dir.fileName.toString()
                        // Below `src` a directory called `build` is a package, not an output directory.
                        val output = name in SKIPPED && start.relativize(dir).none { it.toString() == SOURCES }
                        return if (output || name.startsWith(".")) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        val name = file.fileName.toString()
                        if (name !in SETTINGS && name.substringAfterLast('.', "") !in EXTENSIONS) return FileVisitResult.CONTINUE
                        bytes += attrs.size()
                        if (attrs.size() > MAX_FILE_BYTES || bytes > MAX_BYTES || texts.size + settings.size >= MAX_FILES) throw Unreadable()
                        val text = text(file)
                        val path = top.relativize(file).joinToString("/")
                        if (name in SETTINGS) {
                            // The settings of a nested build: what it includes must lie among the directories read.
                            val nested = included(text).map { file.parent.resolve(it).normalize() }
                            if (nested.any { include -> read.none { include.startsWith(it) } }) throw Unreadable()
                            settings[path] = text
                        } else {
                            texts[path] = text
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = throw Unreadable()
                })
            }
            val roots = directories.filter { directory ->
                Files.isDirectory(top.resolve(directory)) && top.resolve(directory) != root.resolve(SCRIPT_DIRECTORY)
            }
            return LogicSources(texts, roots)
        } catch (_: IOException) {
            return LogicSources(null)
        } catch (_: RuntimeException) {
            return LogicSources(null)
        }
    }

    /** The builds a settings script includes, by constant path; one computed path leaves the logic unread. */
    private fun included(script: String): List<String> {
        val literals = INCLUDE_LITERAL.findAll(script).map { it.groupValues[2] }.toList()
        if (literals.size != INCLUDE.findAll(script).count()) throw Unreadable()
        return literals
    }

    private fun text(file: Path): String {
        if (Files.size(file) > MAX_FILE_BYTES) throw Unreadable()
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString()
        } catch (_: CharacterCodingException) {
            throw Unreadable()
        }
    }
}
