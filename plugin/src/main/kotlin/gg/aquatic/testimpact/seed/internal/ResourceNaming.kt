package gg.aquatic.testimpact.seed.internal

/**
 * Decides whether a string may name the resource at [path], or a directory that holds it, in a way other than its
 * full path. One rule for every string, after the normalisation of [PathForm]:
 *
 * - the string lines up with the directories of the resource and, at its end, with the file: as the path from the
 *   root, as a part of it (a path relative to a package) or behind any prefix (a path in the file system). A
 *   directory has to be equal; the file is matched by its name, by a [nameForms] entry or by any start of the name;
 * - an open string (a wildcard or a placeholder) matches by what precedes the placeholder, the interrupted segment as
 *   a start of a directory or of the file, by the path after its last placeholder or by a constant text between two
 *   placeholders lying along the path; with nothing before it, the constant text after it only has to end the path,
 *   and a bare scheme with a wildcard (`classpath*:**`) is enough. A property placeholder with a default is also
 *   read as that default;
 * - the path of a remote URL ends with the full path of the resource or of its directory;
 * - the string continues below the directory of the resource and ends without an extension;
 * - the string is a root of the source or output layout, or a directory above one; the resource folder of a source
 *   set without `src` (`main/resources`) counts as a whole string.
 *
 * Deliberately wide: a match only costs a full run, a miss would skip a test.
 */
internal class ResourceNaming(path: String) {
    private val lower = path.lowercase()
    private val located: List<String> = lower.split('/')
    private val depth = located.size - 1
    private val file = located[depth]
    private val names: Set<String> = nameForms(file)

    /** Whether [text] may name the resource or a directory that holds it. */
    fun namedBy(text: String): Boolean = namedBy(PathForm.readings(text))

    /** Whether one of the [readings] of a string, from [PathForm.readings], may name the resource. */
    fun namedBy(readings: List<PathForm>): Boolean = readings.any(::matches)

    /** Whether one of the [readings] of a string is the full path of the resource, after any scheme. */
    fun isFullPath(readings: List<PathForm>): Boolean =
        readings.any { !it.open && !it.dotted && !it.remote && it.segments == located }

    /** Whether one of the lower-case [words] is a name the file goes by without its directory. */
    fun namedByWord(words: Set<String>): Boolean = names.any { it in words }

    private fun matches(form: PathForm): Boolean {
        if (form.remote) return endsWithLocated(form.segments)
        val whole = form.segments
        val headless = whole.isEmpty() && form.partial.isEmpty()
        if (form.open && !form.dotted) {
            if (headless && (if (form.tail.isEmpty()) form.wildRoot else "/$lower".endsWith(form.tail))) return true
            val after = form.tailSegments
            if (after.isNotEmpty() && (linesUp(after, false, false) || continuesBelow(after))) return true
            if (form.middles.any(::holdsMiddle)) return true
        }
        if (headless) return false
        val startsLast = form.partial.isNotEmpty()
        if (linesUp(if (startsLast) whole + form.partial else whole, startsLast, form.dotted)) return true
        if (form.dotted || startsLast) return false
        return continuesBelow(whole) || isLayoutRoot(whole)
    }

    /**
     * Whether the path of a remote URL ends with the full path of the resource or with the full directory that holds
     * it: a server that serves the classpath root (`http://localhost:8080/com/acme/core/limits.yml`). A shorter part of
     * either names nothing, a URL is mostly a page or a service, not a file.
     */
    private fun endsWithLocated(segments: List<String>): Boolean {
        fun endsWith(end: List<String>) = segments.size >= end.size && segments.subList(segments.size - end.size, segments.size) == end
        return endsWith(located) || depth > 0 && endsWith(located.subList(0, depth))
    }

    /**
     * Whether the constant text between two placeholders may lie along the path: its first piece ends a segment, its
     * complete segments follow as directories and its last piece starts the next segment (`/i18n/` of `%s/i18n/%s`
     * names every resource below an `i18n` directory, `/limits.` of `%s/limits.%s` every file whose name starts with
     * `limits.`); a text without a slash lies inside one segment. Behind a `..` the text may start anywhere. A text
     * without a letter or a digit (`/` of `%s/%s`) names nothing, like a string without any constant path part.
     */
    private fun holdsMiddle(middle: String): Boolean {
        if (middle.none { it.isLetterOrDigit() }) return false
        val pieces = middle.split('/')
        if (pieces.size == 1) return located.any { middle in it }
        val back = pieces.lastIndexOf("..")
        if (back == pieces.size - 1) return true
        val first = if (back >= 0) "" else pieces[0]
        val inner = pieces.subList(maxOf(back, 0) + 1, pieces.size - 1).filter { it.isNotEmpty() && it != "." }
        val last = pieces[pieces.size - 1]
        return (0..depth - inner.size).any { at ->
            (first.isEmpty() || at > 0 && located[at - 1].endsWith(first)) &&
                inner.indices.all { located[at + it] == inner[it] } &&
                located[at + inner.size].startsWith(last)
        }
    }

    /**
     * A string lines up when it as a whole lies somewhere along the located path, or when its end lies at the start
     * of that path (anything may precede a path from the root). A dotted string is taken as a whole only; since the
     * dots of a file name look like package dots, its pieces from any point on are also joined into the last one
     * (`com.acme.i18n.messages.en` as the directories `com/acme/i18n` and the name `messages.en`).
     */
    private fun linesUp(probe: List<String>, startsLast: Boolean, dotted: Boolean): Boolean {
        if (dotted) {
            return (1..probe.size).any { cut ->
                val joined = if (cut == probe.size) probe else probe.subList(0, cut - 1) + probe.subList(cut - 1, probe.size).joinToString(".")
                (0..depth).any { at -> alignsAt(joined, 0, at, startsLast, true) }
            }
        }
        for (at in 0..depth) {
            if (alignsAt(probe, 0, at, startsLast, false)) return true
        }
        return (1 until probe.size).any { alignsAt(probe, it, 0, startsLast, false) }
    }

    private fun alignsAt(probe: List<String>, from: Int, at: Int, startsLast: Boolean, dotted: Boolean): Boolean {
        val count = probe.size - from
        if (count < 1 || at + count - 1 > depth) return false
        for (i in 0 until count - 1) {
            if (probe[from + i] != located[at + i]) return false
        }
        val last = probe[probe.size - 1]
        val target = at + count - 1
        return when {
            startsLast -> located[target].startsWith(last)
            target < depth -> located[target] == last
            dotted -> last in names
            else -> last in names || file.startsWith(last)
        }
    }

    private fun continuesBelow(segments: List<String>): Boolean {
        if (depth == 0 || '.' in segments[segments.size - 1]) return false
        return (0 until segments.size - depth).any { start -> (0 until depth).all { segments[start + it] == located[it] } }
    }

    private fun isLayoutRoot(segments: List<String>): Boolean = isSourceSetResources(segments) || segments.indices.any { start ->
        val rest = segments.subList(start, segments.size)
        (if (start == 0) LAYOUT_ROOTS + OUTPUT_RELATIVE_ROOTS else LAYOUT_ROOTS).any { root ->
            rest.size <= root.size && rest.indices.all { if (root[it] == ANY) '.' !in rest[it] else root[it] == rest[it] }
        }
    }

    /** `main/resources`, `test/resources`: the resource folder of a source set below `src`, as a whole string only. */
    private fun isSourceSetResources(segments: List<String>): Boolean =
        segments.size == 2 && segments[1] == RESOURCES && '.' !in segments[0]

    companion object {
        private const val ANY = "*"
        private const val RESOURCES = "resources"

        /** Source and output roots by convention; a string that is a prefix of one names a directory above it. */
        private val LAYOUT_ROOTS = listOf(
            listOf("src", ANY, ANY),
            listOf("build", "resources", ANY),
            listOf("build", "classes", ANY, ANY),
            listOf("target", "classes"),
            listOf("target", "test-classes"),
        )

        /** The same roots named from the output directory, which only a whole string can mean. */
        private val OUTPUT_RELATIVE_ROOTS = listOf(
            listOf("resources", ANY),
            listOf("classes", ANY, ANY),
            listOf("test-classes"),
        )

        /** A root spelled piece by piece: the first directory and what follows it in a layout root. */
        private val ROOT_WORDS = mapOf(
            "src" to setOf("main", "test", "resources"),
            "build" to setOf("resources", "classes"),
            "target" to setOf("classes", "test-classes"),
        )

        /**
         * Whether the [words] of one class spell a source or output root (`Path.of("src", "main", "resources")`,
         * `File(buildDir, "resources")` next to a `"build"`). One such word alone is too common to mean a root. The
         * first directory of each of the class's slash [paths] counts as a word, since a root may be split between
         * a word and a path (`Path.of("src", "main/resources")`, `File("src", "test/resources")`).
         */
        fun spellsRoot(words: Collection<String>, paths: Collection<String> = emptyList()): Boolean {
            val lower = words.mapTo(HashSet()) { it.lowercase() }
            for (path in paths) {
                if ('/' in path) lower.add(path.replace('\\', '/').trimStart('/').substringBefore('/').lowercase())
            }
            return ROOT_WORDS.any { (first, next) -> first in lower && next.any { it in lower } }
        }

        private const val NAME_BREAKS = "._-"

        /**
         * The names a file goes by: the file name and the name cut at every `.`, `_` or `-` (`messages` for
         * `messages_de.properties`, `Order` for `Order.hbm.xml`, `application` for `application-dev.yml`), with and
         * without that character, since a name completed at runtime keeps it (`"messages_" + locale`).
         */
        fun nameForms(file: String): Set<String> {
            val forms = hashSetOf(file)
            for (i in 1 until file.length) {
                if (file[i] in NAME_BREAKS) {
                    forms.add(file.substring(0, i))
                    forms.add(file.substring(0, i + 1))
                }
            }
            return forms
        }
    }
}
