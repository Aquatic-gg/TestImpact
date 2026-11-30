package gg.aquatic.testimpact.repository

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Keeps a public repository free of local paths and credentials.
 *
 * Every tracked text file is scanned, sources, fixtures and the recall corpus included. The few lines that name a home
 * directory on purpose (path scrubbing, classpath partitioning, this test) are allowed by file and pattern in [ALLOWED],
 * so a credential or an internal path in the same files is still found.
 */
class RepositoryHygieneTest {

    @Test
    fun `tracked files hold no local path and no credential`() {
        val root = repoRoot()
        val findings = files(root)
            .filterNot { relative -> relative.substringAfterLast('.', "") in BINARY_EXTENSIONS }
            .flatMap { relative -> scan(relative, Files.readAllLines(root.resolve(relative))) }
            .toList()

        assertTrue(findings.isEmpty(), "local paths or credentials in tracked files:\n" + findings.joinToString("\n"))
    }

    @Test
    fun `the patterns recognise what they are meant to`() {
        assertTrue(scan("a", listOf("path C:\\Users\\someone\\x")).isNotEmpty())
        assertTrue(scan("a", listOf("path C:/Users/someone/x")).isNotEmpty())
        assertTrue(scan("a", listOf("path /Users/someone/x")).isNotEmpty())
        assertTrue(scan("a", listOf("path /home/someone/x")).isNotEmpty())
        assertTrue(scan("a", listOf("-----BEGIN PGP PRIVATE KEY BLOCK-----")).isNotEmpty())
        assertTrue(scan("a", listOf("gradle.publish.secret=abc")).isNotEmpty())
        assertTrue(scan("a", listOf("  signingPassword = abc")).isNotEmpty())
        assertTrue(scan("a", listOf("-PsigningKey=abc")).isNotEmpty())
        assertTrue(scan("a", listOf("gradle.publish.key=")).isEmpty())
        assertTrue(scan("a", listOf("val signingKey: Provider<String> = providers.gradleProperty(\"signingKey\")")).isEmpty())
        assertTrue(scan("a", listOf("the <home>/x token")).isEmpty())
    }

    private fun scan(relative: String, lines: List<String>): List<String> =
        lines.withIndex().mapNotNull { (index, line) ->
            val reason = FORBIDDEN.firstOrNull { (name, regex) -> regex.containsMatchIn(line) && (relative to name) !in ALLOWED }?.first
            reason?.let { "$relative:${index + 1}: $it" }
        }

    private fun files(root: Path): Sequence<String> {
        if (Files.exists(root.resolve(".git"))) tracked(root)?.let { return it.asSequence() }
        return Files.walk(root).use { walk ->
            walk.filter { Files.isRegularFile(it) }
                .map { root.relativize(it).invariantSeparatorsPathString }
                .filter { relative -> relative.split('/').none { it in SKIPPED_DIRECTORIES } }
                .toList()
        }.asSequence()
    }

    private fun tracked(root: Path): List<String>? = try {
        val process = ProcessBuilder("git", "ls-files", "-z").directory(root.toFile()).redirectErrorStream(false).start()
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        process.errorStream.readBytes()
        if (process.waitFor() != 0) null else output.split('\u0000').filter { it.isNotEmpty() && Files.isRegularFile(root.resolve(it)) }
    } catch (_: java.io.IOException) {
        null
    }

    private fun repoRoot(): Path =
        Path.of(requireNotNull(System.getProperty("testimpact.repoRoot")) { "testimpact.repoRoot is not set" })

    private companion object {
        val SKIPPED_DIRECTORIES = setOf(".git", "build", ".gradle", ".kotlin", ".idea")
        val BINARY_EXTENSIONS = setOf("jar", "png", "jpg", "ico", "class", "zip")

        /** Files that hold a forbidden pattern on purpose, by file and pattern, each with the reason. */
        val ALLOWED: Map<Pair<String, String>, String> = mapOf(
            ("plugin/src/test/kotlin/gg/aquatic/testimpact/report/PathScrubberTest.kt" to "a Linux home path") to
                "scrubs a path that looks like a home directory",
            ("plugin/src/test/kotlin/gg/aquatic/testimpact/select/gradle/internal/ClasspathPartitionTest.kt" to "a Linux home path") to
                "a relative classpath entry named home",
            ("plugin/src/test/kotlin/gg/aquatic/testimpact/repository/RepositoryHygieneTest.kt" to "a Windows home path") to
                "the pattern examples of this test",
            ("plugin/src/test/kotlin/gg/aquatic/testimpact/repository/RepositoryHygieneTest.kt" to "a macOS home path") to
                "the pattern examples of this test",
            ("plugin/src/test/kotlin/gg/aquatic/testimpact/repository/RepositoryHygieneTest.kt" to "a Linux home path") to
                "the pattern examples of this test",
            ("plugin/src/test/kotlin/gg/aquatic/testimpact/repository/RepositoryHygieneTest.kt" to "an internal worktree path") to
                "the pattern of this test",
            ("plugin/src/test/kotlin/gg/aquatic/testimpact/repository/RepositoryHygieneTest.kt" to "an internal journal path") to
                "the pattern of this test",
            ("plugin/src/test/kotlin/gg/aquatic/testimpact/repository/RepositoryHygieneTest.kt" to "a private key block") to
                "the pattern of this test",
            ("plugin/src/test/kotlin/gg/aquatic/testimpact/repository/RepositoryHygieneTest.kt" to "a credential value") to
                "the pattern examples of this test",
        )

        private const val KEY_NAMES = "gradle\\.publish\\.key|gradle\\.publish\\.secret|signingKey|signingPassword|signing\\.key"

        val FORBIDDEN: List<Pair<String, Regex>> = listOf(
            "a Windows home path" to Regex("[A-Za-z]:[\\\\/]Users[\\\\/]", RegexOption.IGNORE_CASE),
            "a macOS home path" to Regex("/Users/[^/\\s]+"),
            "a Linux home path" to Regex("/home/[A-Za-z0-9_.-]+"),
            "an internal worktree path" to Regex("aquatic-worktrees"),
            "an internal journal path" to Regex("\\.journal"),
            "a private key block" to Regex("-----BEGIN"),
            "a credential value" to Regex("(^\\s*|-P|ORG_GRADLE_PROJECT_)($KEY_NAMES)\\s*=\\s*[^\\s=]"),
        )
    }
}
