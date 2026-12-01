package gg.aquatic.testimpact.seed.internal

/**
 * A string read as a path, in the one normal form every comparison with a resource uses: lower case, forward slashes,
 * no scheme (`classpath:`, `classpath*:`, `file:`, `jar:...!/`, a drive letter) and no empty, `.` or `..` segment.
 * A wildcard or a format placeholder (`*`, `?`, `%s`, `{}`, `${name}`) ends the known part of an [open] form:
 * [segments] are the complete segments before it, [partial] is the segment it interrupts, [tail] the constant text
 * after the last placeholder and [tailSegments] the complete segments of that text. [wildRoot] marks a wildcard
 * directly behind a scheme that locates files (`classpath*:**`, `file:*`), which is a scan of everything. A [dotted]
 * form is the package reading of a string without a slash, its segments split on dots.
 */
internal class PathForm private constructor(
    val segments: List<String>,
    val partial: String,
    val tail: String,
    val tailSegments: List<String>,
    val open: Boolean,
    val wildRoot: Boolean,
    val dotted: Boolean,
) {
    companion object {
        private val REMOTE = listOf("http://", "https://", "ftp://", "ws://", "wss://")
        private val LOCATING_SCHEMES = setOf("classpath", "file", "jar", "glob")
        private val PLACEHOLDER_START = charArrayOf('*', '?', '%', '{')
        private val PLACEHOLDER_END = charArrayOf('*', '?', '%', '{', '}')

        /**
         * The readings of [text]: its path reading and, for a string with a dot and no slash, its package reading.
         * A remote URL has none, it names nothing on the classpath or in the project.
         */
        fun readings(text: String): List<PathForm> {
            val raw = text.replace('\\', '/').lowercase()
            if (REMOTE.any(raw::startsWith)) return emptyList()
            val schemeEnd = schemeEnd(raw)
            var key = raw.substring(schemeEnd + 1).substringAfterLast("!/")
            val cut = key.indexOfAny(PLACEHOLDER_START)
            val open = cut >= 0
            val tail = if (open) afterLastPlaceholder(key) else ""
            val wildRoot = open && key[cut] == '*' && schemeEnd >= 0 &&
                raw.substring(0, schemeEnd).substringBefore(':').trimEnd('*') in LOCATING_SCHEMES
            if (open) key = key.substring(0, cut).trimEnd('$', '#')
            val path = form(key, '/', tail, open, wildRoot, false)
            if ('/' in key || '.' !in key) return listOf(path)
            return listOf(path, form(key, '.', tail, open, wildRoot, true))
        }

        /** The last colon of the constant head; the `*` of `classpath*:` is part of the scheme, not a wildcard. */
        private fun schemeEnd(raw: String): Int {
            val cut = raw.indexOfAny(PLACEHOLDER_START)
            if (cut < 0) return raw.lastIndexOf(':')
            if (raw.startsWith("*:", cut)) return cut + 1
            return raw.lastIndexOf(':', cut)
        }

        private fun afterLastPlaceholder(key: String): String {
            val last = key.lastIndexOfAny(PLACEHOLDER_END)
            var from = last + 1
            if (key[last] == '%') {
                while (from < key.length && !key[from].isLetter()) from++
                if (from < key.length) from++
            }
            return key.substring(from)
        }

        private fun form(key: String, separator: Char, tail: String, open: Boolean, wildRoot: Boolean, dotted: Boolean): PathForm {
            val pieces = key.split(separator)
            return PathForm(
                segments = named(if (open) pieces.dropLast(1) else pieces),
                partial = if (open) pieces.last() else "",
                tail = tail,
                tailSegments = named(tail.substringAfter('/', "").split('/')),
                open = open,
                wildRoot = wildRoot,
                dotted = dotted,
            )
        }

        private fun named(pieces: List<String>): List<String> = pieces.filter { it.isNotEmpty() && it != "." && it != ".." }
    }
}
