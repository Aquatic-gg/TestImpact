package gg.aquatic.testimpact.incremental

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * The text of a [BaselineRecord]: a version line, `repo=`, `build=` and `commit=`, then the snapshot in the format of
 * [SnapshotFile]. It lives in the Gradle user home, shared between builds, so it is untrusted: anything that is not
 * exactly this format, has entries or breaks a bound counts as no baseline.
 */
internal object BaselineFile {
    const val MAX_BYTES: Int = 64 * 1024

    private const val HEADER = "testimpact-baseline 1"
    private const val REPO = "repo="
    private const val BUILD = "build="
    private const val COMMIT = "commit="
    private const val HEAD_LINES = 4
    private val REPO_ID = Regex("[0-9a-f]{64}")
    private val COMMIT_ID = Regex("[0-9a-f]{40,64}")

    /** @return whether [value] is a commit id that is safe in a file name. */
    fun isCommit(value: String): Boolean = COMMIT_ID.matches(value)

    /** @return whether [value] is a build id that is safe in a file name. */
    fun isBuildId(value: String): Boolean = REPO_ID.matches(value)

    /** @return whether [value] is a repository id that is safe in a file name. */
    fun isRepoId(value: String): Boolean = REPO_ID.matches(value)

    /**
     * @return the bytes of [record], or null when it is not a baseline that reads back or is over [MAX_BYTES].
     * Never throws.
     */
    fun encode(record: BaselineRecord): ByteArray? {
        if (!isRepoId(record.repoId) || !isBuildId(record.build) || !isCommit(record.commit)) return null
        val bytes = try {
            (HEADER + "\n" + REPO + record.repoId + "\n" + BUILD + record.build + "\n" + COMMIT + record.commit + "\n" + SnapshotFile.render(record.snapshot))
                .toByteArray(StandardCharsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return bytes.takeIf { it.size <= MAX_BYTES && decode(it) == record }
    }

    /** @return the record in [bytes], or null when they are not exactly this format. Never throws. */
    fun decode(bytes: ByteArray): BaselineRecord? {
        if (bytes.size > MAX_BYTES) return null
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        val lines = text.split('\n', limit = HEAD_LINES + 1)
        if (lines.size <= HEAD_LINES || lines[0] != HEADER) return null
        val repo = lines[1].takeIf { it.startsWith(REPO) }?.removePrefix(REPO)?.takeIf(::isRepoId) ?: return null
        val build = lines[2].takeIf { it.startsWith(BUILD) }?.removePrefix(BUILD)?.takeIf(::isBuildId) ?: return null
        val commit = lines[3].takeIf { it.startsWith(COMMIT) }?.removePrefix(COMMIT)?.takeIf(::isCommit) ?: return null
        val snapshot = SnapshotFile.decode(lines[HEAD_LINES].toByteArray(StandardCharsets.UTF_8)) ?: return null
        if (snapshot.entries.isNotEmpty() || snapshot.mergeBase != commit) return null
        return BaselineRecord(repo, build, commit, snapshot)
    }
}
