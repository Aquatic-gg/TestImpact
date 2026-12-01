package gg.aquatic.testimpact.seed.internal

/**
 * A string read as a path, in the one normal form every comparison with a resource uses: lower case, forward slashes,
 * no scheme (`classpath:`, `classpath*:`, `file:`, `jar:...!/`, a drive letter), no empty or `.` segment and every
 * `..` resolved against the segment before it, cut at a fragment `#` (`order.json#/definitions/x`).
 * A wildcard or a format placeholder (`*`, `?`, `%s`, `{}`, `${name}`) ends the known part of an [open] form:
 * [segments] are the complete segments before it, [partial] is the segment it interrupts, [tail] the constant text
 * after the last placeholder and [tailSegments] the complete segments of that text; [middles] are the constant texts
 * between two placeholders (`/i18n/` of `%s/i18n/%s`). [wildRoot] marks a wildcard directly behind a scheme that
 * locates files (`classpath*:**`, `file:*`), which is a scan of everything. A [dotted] form is the package reading of
 * a string without a slash, its segments split on dots. A [remote] form is the path of a remote URL after its host and
 * port, without the query (`http://localhost:8080/com/acme/x.yml?v=1` as `com/acme/x.yml`), read as written.
 */
internal class PathForm private constructor(
    val segments: List<String>,
    val partial: String,
    val tail: String,
    val tailSegments: List<String>,
    val middles: List<String>,
    val open: Boolean,
    val wildRoot: Boolean,
    val dotted: Boolean,
    val remote: Boolean = false,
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
         * A remote URL has only its [remote] reading, since a server may serve the classpath root. A glob group is
         * read as each of its alternatives (`*.{yml,yaml}` as `*.yml` and `*.yaml`), a property placeholder with a
         * default also as that default (`${limits.file:classpath:core/limits.yml}` as `classpath:core/limits.yml`),
         * and a string that looks like a regular expression (`.*`, `.+`, `\.`) is read both as written and as the
         * pattern it describes (`.*\.yml` as `*.yml`).
         */
        fun readings(text: String): List<PathForm> {
            val lower = unglued(text.lowercase())
            val spellings = LinkedHashSet<String>()
            alternatives(lower, spellings)
            regexSpelling(lower)?.let { alternatives(it, spellings) }
            return spellings.flatMap(::readingsOf)
        }

        /**
         * [text] without the punctuation a list or a map glues to a path: a trailing comma, and a brace at either end
         * that no other brace of the text matches (`{file=core/x.yml, n=1}` cut at spaces gives `core/x.yml,`, `1}`).
         */
        fun unglued(text: String): String {
            var from = 0
            var to = text.length
            var opens = text.count { it == '{' }
            var closes = text.count { it == '}' }
            while (to > from) {
                when {
                    text[to - 1] == ',' -> to--
                    text[to - 1] == '}' && closes > opens -> to--.also { closes-- }
                    text[from] == '{' && opens > closes -> from++.also { opens-- }
                    else -> break
                }
            }
            return text.substring(from, to)
        }

        /**
         * [text] with each glob group replaced by every one of its alternatives and each property placeholder with a
         * default also replaced by that default; past [MAX_SPELLINGS] a spelling is kept with its group, which as a
         * placeholder names more, never less.
         */
        private fun alternatives(text: String, out: MutableSet<String>) {
            if (out.size >= MAX_SPELLINGS) {
                out.add(text)
                return
            }
            for (filled in withDefaults(text)) alternatives(filled, out)
            val group = globGroup(text)
            if (group == null) {
                out.add(text)
                return
            }
            for (alternative in text.substring(group.first + 1, group.last).split(',')) {
                alternatives(text.substring(0, group.first) + alternative + text.substring(group.last + 1), out)
            }
        }

        /**
         * [text] once for every `${name:default}` placeholder in it (Spring, Maven, Logback; `${name:-default}` of a
         * shell), with that placeholder replaced by its default; the placeholder spelling stays a reading of its own.
         */
        private fun withDefaults(text: String): List<String> {
            val filled = ArrayList<String>(0)
            var open = text.indexOf("\${")
            while (open >= 0) {
                val close = matchingBrace(text, open + 1)
                if (close < 0) break
                val inner = text.substring(open + 2, close)
                val colon = inner.indexOf(':')
                if (colon >= 0) {
                    val default = inner.substring(colon + 1)
                    filled.add(text.substring(0, open) + default + text.substring(close + 1))
                    if (default.startsWith('-')) filled.add(text.substring(0, open) + default.substring(1) + text.substring(close + 1))
                }
                open = text.indexOf("\${", open + 2)
            }
            return filled
        }

        private fun matchingBrace(text: String, open: Int): Int {
            var depth = 0
            for (i in open until text.length) {
                when (text[i]) {
                    '{' -> depth++
                    '}' -> if (--depth == 0) return i
                }
            }
            return -1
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
            val raw = withoutFragment(spelling.replace('\\', '/'))
            REMOTE.firstOrNull(raw::startsWith)?.let { return remoteReadings(raw.substring(it.length)) }
            val schemeEnd = schemeEnd(raw)
            var key = raw.substring(schemeEnd + 1).substringAfterLast("!/")
            val cut = key.indexOfAny(PLACEHOLDER_START)
            val open = cut >= 0
            val tail = if (open) afterLastPlaceholder(key) else ""
            val middles = if (open) middlesOf(key, cut) else emptyList()
            val wildRoot = open && key[cut] == '*' && schemeEnd >= 0 &&
                raw.substring(0, schemeEnd).substringBefore(':').trimEnd('*') in LOCATING_SCHEMES
            if (open) key = key.substring(0, cut).trimEnd('$', '#')
            val path = form(key, '/', tail, middles, open, wildRoot, false)
            if ('/' in key || '.' !in key) return listOf(path)
            return listOf(path, form(key, '.', tail, middles, open, wildRoot, true))
        }

        /** The path of a remote URL [afterScheme] behind its host and port, up to a query; a bare host names nothing. */
        private fun remoteReadings(afterScheme: String): List<PathForm> {
            val slash = afterScheme.indexOf('/')
            if (slash < 0) return emptyList()
            val segments = named(afterScheme.substring(slash + 1).substringBefore('?').split('/'))
            if (segments.isEmpty()) return emptyList()
            return listOf(PathForm(segments, "", "", emptyList(), emptyList(), open = false, wildRoot = false, dotted = false, remote = true))
        }

        /** [raw] up to a fragment `#`; a `#{` starts an expression, which is a placeholder. */
        private fun withoutFragment(raw: String): String {
            var hash = raw.indexOf('#')
            while (hash >= 0 && hash + 1 < raw.length && raw[hash + 1] == '{') hash = raw.indexOf('#', hash + 1)
            return if (hash < 0) raw else raw.substring(0, hash)
        }

        /**
         * The constant texts between two placeholders of [key] from its first placeholder at [cut] on, without the
         * `$` or `#` that opens the next one; the text after the last placeholder is the tail, not a middle.
         */
        private fun middlesOf(key: String, cut: Int): List<String> {
            val middles = ArrayList<String>(0)
            var i = cut
            while (i < key.length) {
                i = afterPlaceholder(key, i)
                val start = i
                while (i < key.length && key[i] !in PLACEHOLDER_END) i++
                if (i >= key.length) break
                val middle = key.substring(start, i).trimEnd('$', '#')
                if (middle.isNotEmpty()) middles.add(middle)
            }
            return middles
        }

        /** The index after the placeholder at [at]: `*`, `?`, `}`, a `%` with its flags and conversion, a `{...}`. */
        private fun afterPlaceholder(key: String, at: Int): Int {
            var i = at + 1
            when (key[at]) {
                '%' -> {
                    while (i < key.length && !key[i].isLetter()) i++
                    if (i < key.length) i++
                }
                '{' -> {
                    val close = key.indexOf('}', i)
                    i = if (close < 0) key.length else close + 1
                }
            }
            return i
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

        private fun form(
            key: String,
            separator: Char,
            tail: String,
            middles: List<String>,
            open: Boolean,
            wildRoot: Boolean,
            dotted: Boolean,
        ): PathForm {
            val pieces = key.split(separator)
            return PathForm(
                segments = named(if (open) pieces.dropLast(1) else pieces),
                partial = if (open) pieces.last() else "",
                tail = tail,
                tailSegments = named(tail.substringAfter('/', "").split('/')),
                middles = middles,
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
