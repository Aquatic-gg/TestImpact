package gg.aquatic.testimpact.seed.internal

/**
 * A string read as a path, in the one normal form every comparison with a resource uses: lower case, forward slashes,
 * no scheme (`classpath:`, `classpath*:`, `file:`, `jar:...!/`, a drive letter), no empty or `.` segment and every
 * `..` resolved against the segment before it.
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

        private const val MAX_SPELLINGS = 32
        private val REGEX_MARKS = listOf(".*", ".+", "\\.")

        /**
         * The readings of [text]: its path reading and, for a string with a dot and no slash, its package reading.
         * A remote URL has none, it names nothing on the classpath or in the project. A glob group is read as each of
         * its alternatives (`*.{yml,yaml}` as `*.yml` and `*.yaml`), and a string that looks like a regular expression
         * (`.*`, `.+`, `\.`) is read both as written and as the pattern it describes (`.*\.yml` as `*.yml`).
         */
        fun readings(text: String): List<PathForm> {
            val lower = text.lowercase()
            val spellings = LinkedHashSet<String>()
            alternatives(lower, spellings)
            regexSpelling(lower)?.let { alternatives(it, spellings) }
            return spellings.flatMap(::readingsOf)
        }

        /**
         * [text] with each glob group replaced by every one of its alternatives; past [MAX_SPELLINGS] a spelling is kept
         * with its group, which as a placeholder names more, never less.
         */
        private fun alternatives(text: String, out: MutableSet<String>) {
            val group = globGroup(text)
            if (group == null || out.size >= MAX_SPELLINGS) {
                out.add(text)
                return
            }
            for (alternative in text.substring(group.first + 1, group.last).split(',')) {
                alternatives(text.substring(0, group.first) + alternative + text.substring(group.last + 1), out)
            }
        }

        /**
         * The first `{a,b}` group of a glob; a `${a,b}` property and a `{0,number}` message argument are placeholders,
         * not alternatives.
         */
        private fun globGroup(text: String): IntRange? {
            var open = text.indexOf('{')
            while (open >= 0) {
                val close = text.indexOf('}', open + 1)
                if (close < 0) return null
                val inner = text.substring(open + 1, close)
                val property = open > 0 && text[open - 1] == '$'
                if (',' in inner && '{' !in inner && !property && !inner.first().isDigit()) return open..close
                open = text.indexOf('{', open + 1)
            }
            return null
        }

        /** A regular expression as a glob: a class, an escaped letter or a repeated any-character is a wildcard. */
        private fun regexSpelling(text: String): String? {
            if (REGEX_MARKS.none(text::contains)) return null
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val next = if (i + 1 < text.length) text[i + 1] else null
                when {
                    c == '\\' && next != null -> out.append(if (next.isLetterOrDigit()) '*' else next).also { i++ }
                    c == '.' && next != null && next in "*+?" -> out.append('*').also { i++ }
                    c == '[' || c == '(' -> {
                        val end = text.indexOf(if (c == '[') ']' else ')', i + 1)
                        out.append('*')
                        if (end < 0) break
                        i = end
                    }
                    c == '+' -> out.append('*')
                    c == '^' || c == '$' && next != '{' -> Unit
                    else -> out.append(c)
                }
                i++
            }
            return out.toString()
        }

        private fun readingsOf(spelling: String): List<PathForm> {
            val raw = spelling.replace('\\', '/')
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

        /** The segments without empty and `.` ones; an inner `..` takes back the segment before it, a leading one goes. */
        private fun named(pieces: List<String>): List<String> {
            val result = ArrayList<String>(pieces.size)
            for (piece in pieces) {
                when (piece) {
                    "", "." -> Unit
                    ".." -> if (result.isNotEmpty()) result.removeAt(result.size - 1)
                    else -> result.add(piece)
                }
            }
            return result
        }
    }
}
