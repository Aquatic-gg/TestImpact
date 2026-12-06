package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.gradle.internal.AtomicFile
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * The marker file of the last green full run. It is read from the build directory, so it is untrusted: anything that
 * does not look exactly like a marker counts as no marker.
 */
internal object RunHistory {
    private const val HEADER = "format=1"
    private const val TOOLCHAIN_KEY = "toolchain="
    private const val CLASSPATH_KEY = "classpath="
    private const val CONFIG_KEY = "config="
    private const val DIGEST_LENGTH = 64
    private const val MAX_BYTES = 4096
    private const val MAX_TOOLCHAIN = 200

    /** @return the record, or null when the file is missing, oversized, not text or not a marker. Never throws. */
    fun read(file: Path): RunRecord? = try {
        Files.newInputStream(file).use { it.readNBytes(MAX_BYTES + 1) }.takeIf { it.size <= MAX_BYTES }?.let(::parse)
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    /** @return false when the marker could not be written. Never throws. */
    fun write(file: Path, record: RunRecord): Boolean = try {
        val toolchain = record.toolchain?.takeIf(::valid)
        val classpath = record.classpath?.takeIf(::digest)
        val config = record.config?.takeIf(::digest)
        AtomicFile.write(file, buildString {
            append(HEADER).append('\n')
            if (toolchain != null) append(TOOLCHAIN_KEY).append(toolchain).append('\n')
            if (classpath != null) append(CLASSPATH_KEY).append(classpath).append('\n')
            if (config != null) append(CONFIG_KEY).append(config).append('\n')
        })
        true
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    private fun parse(bytes: ByteArray): RunRecord? {
        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        val lines = text.lines()
        if (lines.firstOrNull() != HEADER) return null
        val body = lines.drop(1)
        val value = body.firstOrNull { it.startsWith(TOOLCHAIN_KEY) }?.removePrefix(TOOLCHAIN_KEY)
        if (value != null && !valid(value)) return null
        // A fingerprint that is not a digest counts as none: the marker stays readable, the narrowing is refused.
        val classpath = body.firstOrNull { it.startsWith(CLASSPATH_KEY) }?.removePrefix(CLASSPATH_KEY)?.takeIf(::digest)
        val config = body.firstOrNull { it.startsWith(CONFIG_KEY) }?.removePrefix(CONFIG_KEY)?.takeIf(::digest)
        return RunRecord(value, classpath, config)
    }

    private fun digest(value: String): Boolean = value.length == DIGEST_LENGTH && value.all { it in '0'..'9' || it in 'a'..'f' }

    private fun valid(toolchain: String): Boolean =
        toolchain.isNotEmpty() && toolchain.length <= MAX_TOOLCHAIN && toolchain.none(Char::isISOControl)
}
