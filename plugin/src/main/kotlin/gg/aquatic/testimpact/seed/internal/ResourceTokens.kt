package gg.aquatic.testimpact.seed.internal

import java.nio.charset.Charset
import java.util.TreeSet

/**
 * Finds dotted identifier tokens and path-like strings in resource bytes without decoding the file; only UTF-16 text
 * is decoded first ([fromUtf16]), since a NUL beside every ASCII character hides each token from the byte scan.
 */
internal object ResourceTokens {
    private const val MAX_TOKEN = 512
    private const val META_INF = "META-INF/"
    private val TEXT_EXTENSIONS = setOf("yml", "yaml", "properties", "json", "xml", "conf", "toml", "txt", "mf")
    private val OPAQUE_META_INF_EXTENSIONS = setOf("kotlin_module", "sf", "rsa", "dsa", "ec")

    /**
     * A resource whose content is scanned for class and package names: text files and files under `META-INF/`,
     * except Kotlin module metadata and signature files, whose names are not references.
     */
    fun isDescriptor(path: String): Boolean {
        val extension = extensionOf(path)
        if (path.startsWith(META_INF)) return extension !in OPAQUE_META_INF_EXTENSIONS
        return extension in TEXT_EXTENSIONS
    }

    /** Whether [path] has the extension of a text format; a file under `META-INF/` may be binary without one. */
    fun hasTextExtension(path: String): Boolean = extensionOf(path) in TEXT_EXTENSIONS

    private fun extensionOf(path: String): String {
        val dot = path.lastIndexOf('.')
        return if (dot > path.lastIndexOf('/')) path.substring(dot + 1).lowercase() else ""
    }

    /**
     * Tokens are identifier segments joined by single dots, start after a non-identifier byte and hold at least one
     * dot. A token longer than 512 characters is dropped; a non-ASCII byte ends a token. The scan stops once more than
     * [limit] distinct tokens are found.
     */
    fun scan(bytes: ByteArray, limit: Int = Int.MAX_VALUE): List<String> {
        val tokens = TreeSet<String>()
        var i = 0
        while (i < bytes.size && tokens.size <= limit) {
            if (!isIdentifier(bytes[i])) {
                i++
                continue
            }
            val start = i
            var dots = 0
            while (true) {
                while (i < bytes.size && isIdentifier(bytes[i])) i++
                if (i + 1 < bytes.size && bytes[i] == DOT && isIdentifier(bytes[i + 1])) {
                    dots++
                    i++
                } else {
                    break
                }
            }
            val length = i - start
            if (dots > 0 && length <= MAX_TOKEN) tokens.add(String(bytes, start, length, Charsets.US_ASCII))
        }
        return tokens.toList()
    }

    /**
     * Path-like runs of identifier characters and `. - / \ : * ? % { } !` that are not plain dotted tokens: they hold
     * a slash, or a dot beside a character a token cannot hold (`core/limits.yml`, `classpath:conf/app-*.xml`,
     * `rate-limits.yml`). A trailing `.` or `:` is punctuation and a run right after `<` is a closing tag,
     * not a path. Runs under 2 or over 512 characters are dropped. The scan stops once more than [limit] distinct runs
     * are found.
     */
    fun paths(bytes: ByteArray, limit: Int = Int.MAX_VALUE): List<String> {
        val paths = TreeSet<String>()
        var i = 0
        while (i < bytes.size && paths.size <= limit) {
            if (!isPathByte(bytes[i])) {
                i++
                continue
            }
            val start = i
            while (i < bytes.size && isPathByte(bytes[i])) i++
            if (start > 0 && bytes[start - 1] == LESS_THAN) continue
            var end = i
            while (end > start && (bytes[end - 1] == DOT || bytes[end - 1] == COLON)) end--
            if (end - start !in MIN_PATH..MAX_TOKEN) continue
            val text = String(bytes, start, end - start, Charsets.US_ASCII)
            if (isPathLike(text)) paths.add(text)
        }
        return paths.toList()
    }

    private fun isPathLike(text: String): Boolean {
        if ('/' in text || '\\' in text) return true
        return '.' in text && text.any { it != '.' && !isIdentifier(it.code.toByte()) }
    }

    /** How much of a resource that is no descriptor is looked at to tell text from binary content. */
    const val TEXT_SNIFF_BYTES = 512

    /**
     * Whether [head], the start of a file, looks like text: no control byte other than tab, line feed, form feed,
     * carriage return and escape. Every common binary format (images, fonts, archives, class files) has one early.
     */
    fun looksLikeText(head: ByteArray): Boolean = head.none { isControl(it.toInt()) }

    /**
     * Whether [bytes] are UTF-16 text: they start with a byte order mark, or a NUL stands beside at least three of
     * four characters of the first [TEXT_SNIFF_BYTES] (ASCII text saved as UTF-16, a Windows "Unicode" export).
     */
    fun isUtf16(bytes: ByteArray): Boolean = utf16Charset(bytes) != null

    /**
     * The text of UTF-16 [bytes] encoded as UTF-8, which the scans read like any other text file (a character outside
     * ASCII ends a token there); null when it is no text after all, a control character or a NUL among its characters.
     */
    fun fromUtf16(bytes: ByteArray): ByteArray? {
        val charset = utf16Charset(bytes) ?: return null
        val skip = if (hasByteOrderMark(bytes)) 2 else 0
        val text = String(bytes, skip, bytes.size - skip, charset)
        if (text.any { isControl(it.code) }) return null
        return text.toByteArray(Charsets.UTF_8)
    }

    private fun utf16Charset(bytes: ByteArray): Charset? {
        if (hasByteOrderMark(bytes)) return if (bytes[0] == BOM_LOW) Charsets.UTF_16LE else Charsets.UTF_16BE
        val pairs = minOf(bytes.size, TEXT_SNIFF_BYTES) / 2
        if (pairs < 2) return null
        var nulSecond = 0
        var nulFirst = 0
        for (k in 0 until pairs) {
            val first = bytes[2 * k].toInt()
            val second = bytes[2 * k + 1].toInt()
            if (second == 0 && first != 0) nulSecond++
            if (first == 0 && second != 0) nulFirst++
        }
        return when {
            nulSecond * 4 >= pairs * 3 -> Charsets.UTF_16LE
            nulFirst * 4 >= pairs * 3 -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun hasByteOrderMark(bytes: ByteArray): Boolean =
        bytes.size >= 2 && (bytes[0] == BOM_LOW && bytes[1] == BOM_HIGH || bytes[0] == BOM_HIGH && bytes[1] == BOM_LOW)

    private fun isControl(c: Int): Boolean =
        c in 0 until 0x20 && c != TAB && c != LINE_FEED && c != FORM_FEED && c != CARRIAGE_RETURN && c != ESCAPE || c == DELETE

    private val BOM_LOW: Byte = 0xFF.toByte()
    private val BOM_HIGH: Byte = 0xFE.toByte()

    private const val TAB = 0x09
    private const val LINE_FEED = 0x0A
    private const val FORM_FEED = 0x0C
    private const val CARRIAGE_RETURN = 0x0D
    private const val ESCAPE = 0x1B
    private const val DELETE = 0x7F

    private const val MIN_PATH = 2
    private const val PATH_PUNCTUATION = ".-/\\:*?%{}!"
    private const val DOT: Byte = '.'.code.toByte()
    private const val COLON: Byte = ':'.code.toByte()
    private const val LESS_THAN: Byte = '<'.code.toByte()

    private fun isPathByte(b: Byte): Boolean = isIdentifier(b) || b.toInt().toChar() in PATH_PUNCTUATION

    private fun isIdentifier(b: Byte): Boolean {
        val c = b.toInt()
        return c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c == '_'.code || c == '$'.code
    }
}
