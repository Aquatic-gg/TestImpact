package gg.aquatic.testimpact.incremental

import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.gradle.internal.AtomicFile
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * The snapshot file of one Test task: UTF-8 text, a version line, one `key=value` line per field and one `entry=` line
 * per changed file with tab-separated columns. It lives in the build directory, so it is untrusted: anything that does
 * not look exactly like a snapshot of this format counts as no snapshot.
 */
internal object SnapshotFile {
    const val MAX_BYTES: Int = 16 * 1024 * 1024
    const val MAX_ENTRIES: Int = 50_000
    const val MAX_LINE: Int = 8 * 1024

    private const val HEADER = "testimpact-incremental 1"
    private const val ENTRY = "entry"
    private const val ID_LENGTH = 12
    private const val SHA_LENGTH = 64
    private val HEADER_KEYS = listOf(
        "plugin", "task", "written-at", "base-ref", "base-commit", "merge-base", "toolchain", "settings", "filter", "selection",
    )
    private val HASH_KEYS = setOf("settings", "filter", "selection")

    /** @return the snapshot, or null when the file is missing, oversized, not text, not this format or breaks a bound. Never throws. */
    fun read(file: Path): TreeSnapshot? = readWithId(file)?.first

    /** Like [read], with the [id] of the text that was parsed, so a file replaced meanwhile cannot name another snapshot. */
    fun readWithId(file: Path): Pair<TreeSnapshot, String>? = try {
        val bytes = Files.newInputStream(file).use { it.readNBytes(MAX_BYTES + 1) }
        if (bytes.size > MAX_BYTES) null else decode(bytes)?.let { it to id(String(bytes, StandardCharsets.UTF_8)) }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    /** @return false when the snapshot could not be written or would not read back. Never throws. */
    fun write(file: Path, snapshot: TreeSnapshot, maxBytes: Int = MAX_BYTES): Boolean = try {
        val bytes = render(snapshot).toByteArray(StandardCharsets.UTF_8)
        val readable = bytes.size <= maxBytes && decode(bytes) != null
        if (readable) AtomicFile.write(file, bytes)
        readable
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    /**
     * The text of [snapshot], entries sorted.
     *
     * @throws IllegalArgumentException when a value holds a control character
     */
    fun render(snapshot: TreeSnapshot): String {
        val values = listOf(
            snapshot.pluginVersion, snapshot.task, snapshot.writtenAt, snapshot.baseRef, snapshot.baseCommit,
            snapshot.mergeBase, snapshot.toolchain, snapshot.settings, snapshot.filter, snapshot.selection,
        )
        for (value in values) require(value.none(Char::isISOControl)) { "a snapshot value holds a control character" }
        val out = StringBuilder(HEADER).append('\n')
        for ((key, value) in HEADER_KEYS.zip(values)) out.append(key).append('=').append(value).append('\n')
        for (line in snapshot.entries.map(::entryLine).sorted()) out.append(ENTRY).append('=').append(line).append('\n')
        return out.toString()
    }

    /** The short id that names a snapshot in a report: the first 12 hex digits of the SHA-256 of its [text]. */
    fun id(text: String): String = ContentHash.sha256(text).take(ID_LENGTH)

    private fun entryLine(entry: SnapshotEntry): String {
        val paths = listOfNotNull(entry.oldPath, entry.newPath)
        for (path in paths) require(path.none(Char::isISOControl)) { "a snapshot path holds a control character" }
        return listOf(entry.status.name, entry.oldPath.orEmpty(), entry.newPath.orEmpty(), entry.content, entry.output)
            .joinToString("\t")
    }

    /** @return the snapshot in [bytes], or null when they are not exactly this format. The size is the caller's to bound. */
    internal fun decode(bytes: ByteArray): TreeSnapshot? {
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        if (text.isEmpty() || !text.endsWith("\n") || '\r' in text) return null
        val lines = text.dropLast(1).split('\n')
        if (lines.first() != HEADER || lines.any { it.length > MAX_LINE }) return null
        val fields = HashMap<String, String>()
        val entries = ArrayList<SnapshotEntry>()
        for (line in lines.drop(1)) {
            val at = line.indexOf('=')
            if (at <= 0) return null
            val key = line.substring(0, at)
            val value = line.substring(at + 1)
            if (key == ENTRY) {
                if (entries.size >= MAX_ENTRIES) return null
                entries.add(parseEntry(value) ?: return null)
            } else if (key !in HEADER_KEYS || key in fields || !validValue(key, value)) {
                return null
            } else {
                fields[key] = value
            }
        }
        if (fields.size != HEADER_KEYS.size) return null
        return TreeSnapshot(
            pluginVersion = fields.getValue("plugin"),
            task = fields.getValue("task"),
            writtenAt = fields.getValue("written-at"),
            baseRef = fields.getValue("base-ref"),
            baseCommit = fields.getValue("base-commit"),
            mergeBase = fields.getValue("merge-base"),
            toolchain = fields.getValue("toolchain"),
            settings = fields.getValue("settings"),
            filter = fields.getValue("filter"),
            selection = fields.getValue("selection"),
            entries = entries,
        )
    }

    private fun validValue(key: String, value: String): Boolean = when {
        value.any(Char::isISOControl) -> false
        key in HASH_KEYS -> isHash(value)
        key == "written-at" -> try {
            Instant.parse(value)
            true
        } catch (_: DateTimeParseException) {
            false
        }
        else -> true
    }

    private fun parseEntry(value: String): SnapshotEntry? {
        val columns = value.split('\t')
        if (columns.size != 5) return null
        val status = ChangeStatus.entries.firstOrNull { it.name == columns[0] } ?: return null
        val oldPath = columns[1].takeIf { it.isNotEmpty() }
        val newPath = columns[2].takeIf { it.isNotEmpty() }
        if (oldPath == null && newPath == null) return null
        if (listOfNotNull(oldPath, newPath).any { path -> path.any(Char::isISOControl) }) return null
        val content = columns[3]
        val output = columns[4]
        val contentValid = content == ContentHash.ABSENT || content == ContentHash.OPAQUE || isHash(content)
        val outputValid = output == OutputFingerprint.NONE || output == OutputFingerprint.OPAQUE || isHash(output)
        return if (contentValid && outputValid) SnapshotEntry(status, oldPath, newPath, content, output) else null
    }

    private fun isHash(value: String): Boolean =
        value.length == SHA_LENGTH && value.all { it in '0'..'9' || it in 'a'..'f' }
}
