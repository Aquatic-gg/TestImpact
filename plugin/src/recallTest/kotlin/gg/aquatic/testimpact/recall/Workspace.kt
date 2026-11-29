package gg.aquatic.testimpact.recall

import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * A throw-away git work tree the harness mutates. A corpus is copied into one; an external project is only cloned from its
 * committed HEAD, so nothing is ever written into the path the user gave and uncommitted work is not measured.
 */
internal class Workspace private constructor(val root: Path, val treeSha: String) : AutoCloseable {

    /** Best effort: a locked file on Windows leaves a stale temp directory, never a failed run. */
    override fun close() = deleteTree(root)

    companion object {
        private val TOKEN_FILES = setOf("kts", "gradle", "properties", "toml", "xml")

        /** Best effort, read-only git objects included; a locked file stays behind. */
        fun deleteTree(directory: Path) {
            if (!Files.exists(directory)) return
            try {
                Files.walkFileTree(directory, object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        file.toFile().setWritable(true)
                        try {
                            Files.deleteIfExists(file)
                        } catch (_: IOException) {
                            // a locked file stays behind
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        try {
                            Files.deleteIfExists(dir)
                        } catch (_: IOException) {
                            // a directory with a locked file stays behind
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
                })
            } catch (_: IOException) {
                // unreadable tree: nothing more to delete
            }
        }

        /** Copies [corpus] under [parent] with every `@NAME@` of [tokens] replaced in build files and commits it. */
        fun corpus(corpus: Path, parent: Path, seed: Long, tokens: Map<String, String>): Workspace {
            require(Files.isDirectory(corpus)) { "The recall corpus directory does not exist: $corpus" }
            val root = newRoot(parent, seed)
            Files.walkFileTree(corpus, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.createDirectories(root.resolve(corpus.relativize(dir).toString()))
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val target = root.resolve(corpus.relativize(file).toString())
                    if (file.fileName.toString().substringAfterLast('.', "") in TOKEN_FILES) {
                        val text = tokens.entries.fold(Files.readString(file)) { content, (name, value) ->
                            content.replace("@$name@", value)
                        }
                        Files.writeString(target, text)
                    } else {
                        Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING)
                    }
                    return FileVisitResult.CONTINUE
                }
            })
            RecallGit.run(root, "init", "-q", "-b", "main")
            RecallGit.run(root, "add", "-A")
            RecallGit.run(root, "commit", "-q", "-m", "corpus")
            return Workspace(root, RecallGit.run(root, "rev-parse", "HEAD").trim())
        }

        /** @throws IllegalArgumentException when [project] is not a git work tree */
        fun external(project: Path, parent: Path, seed: Long): Workspace {
            val source = project.toAbsolutePath().normalize()
            val inside = try {
                RecallGit.run(source, "rev-parse", "--is-inside-work-tree").trim()
            } catch (e: IllegalStateException) {
                throw IllegalArgumentException("The recall project is not a git work tree: $source", e)
            }
            require(inside == "true") { "The recall project is not a git work tree: $source" }
            val sha = RecallGit.run(source, "rev-parse", "HEAD").trim()
            val root = newRoot(parent, seed)
            RecallGit.run(parent, "clone", "-q", "--local", "--no-hardlinks", source.toString(), root.toString())
            RecallGit.run(root, "remote", "remove", "origin")
            return Workspace(root, sha)
        }

        private fun newRoot(parent: Path, seed: Long): Path {
            Files.createDirectories(parent)
            return Files.createTempDirectory(parent, "$seed-")
        }
    }
}
