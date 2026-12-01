package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Runs git without the developer's global or system configuration, so a workspace behaves the same on every machine. */
internal object RecallGit {
    private const val TIMEOUT_MINUTES = 10L

    // A commit may start a detached `git maintenance`, which creates and deletes files under .git while a test walks it.
    private val QUIET_CONFIG = listOf(
        "-c", "core.autocrlf=false", "-c", "commit.gpgsign=false",
        "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "gc.autoDetach=false",
    )

    private val emptyConfig: Path by lazy {
        Files.createTempFile("recall-gitconfig", "").also { it.toFile().deleteOnExit() }
    }

    fun run(directory: Path, vararg args: String): String {
        val command = listOf("git") + QUIET_CONFIG + args
        val builder = ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true)
        builder.environment().apply {
            put("GIT_CONFIG_GLOBAL", emptyConfig.toString())
            put("GIT_CONFIG_NOSYSTEM", "1")
            put("GIT_AUTHOR_NAME", "Recall")
            put("GIT_AUTHOR_EMAIL", "recall@example.invalid")
            put("GIT_COMMITTER_NAME", "Recall")
            put("GIT_COMMITTER_EMAIL", "recall@example.invalid")
        }
        val process = builder.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) { "git ${args.first()} timed out" }
        check(process.exitValue() == 0) { "git ${args.first()} failed: ${output.take(500)}" }
        return output
    }
}
