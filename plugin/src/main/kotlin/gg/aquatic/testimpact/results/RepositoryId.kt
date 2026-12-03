package gg.aquatic.testimpact.results

import gg.aquatic.testimpact.change.internal.GitFailure
import gg.aquatic.testimpact.change.internal.GitRunner
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

/**
 * Names a repository by its root commits, so every worktree and clone of it gets the same id and another
 * repository never does. The roots are those reachable from `HEAD`; a shallow clone, an unborn branch, a missing
 * git or anything unexpected in the output gives null, and the caller then does not share anything.
 */
internal object RepositoryId {
    private val COMMIT = Regex("[0-9a-f]{40}|[0-9a-f]{64}")
    private const val DOMAIN = "testimpact-repository 1"

    /** 64 lowercase hex characters, or null when no stable id can be read from [workDir]. */
    fun of(workDir: Path, git: GitRunner = GitRunner()): String? = try {
        val shallow = output(git, workDir, "rev-parse", "--is-shallow-repository")
        if (shallow?.trim() != "false") null else idOf(output(git, workDir, "rev-list", "--max-parents=0", "HEAD"))
    } catch (e: GitFailure) {
        null
    }

    private fun idOf(listing: String?): String? {
        val roots = listing?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct()?.sorted()
        if (roots.isNullOrEmpty() || roots.any { !COMMIT.matches(it) }) return null
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(DOMAIN.toByteArray(Charsets.UTF_8))
        for (root in roots) digest.update(("\n" + root).toByteArray(Charsets.UTF_8))
        return HexFormat.of().formatHex(digest.digest())
    }

    private fun output(git: GitRunner, workDir: Path, vararg args: String): String? {
        val result = git.run(workDir, args.toList())
        return if (result.exitCode == 0) String(result.stdout, Charsets.UTF_8) else null
    }
}
