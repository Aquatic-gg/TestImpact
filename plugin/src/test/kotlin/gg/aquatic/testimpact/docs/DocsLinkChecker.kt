package gg.aquatic.testimpact.docs

import java.nio.file.Files
import java.nio.file.Path

/**
 * Checks the links of the README, the changelog, the contributing guide and the pages of `docs/wiki/`:
 * relative links must reach a file, a link to a heading must reach a heading, and an absolute link to this
 * repository's wiki or README must reach the page or the file the repository holds the source of.
 */
internal class DocsLinkChecker(private val root: Path) {

    private val wikiDir: Path = root.resolve("docs/wiki")
    private val headings = HashMap<Path, Set<String>>()

    fun problems(): List<String> = buildList {
        for (file in documents()) {
            for ((number, target) in linksOf(file)) {
                check(file, target)?.let { add("${root.relativize(file).toString().replace('\\', '/')}:$number  $target  $it") }
            }
        }
    }

    fun documents(): List<Path> =
        listOf("README.md", "CHANGELOG.md", "CONTRIBUTING.md").map(root::resolve).filter(Files::exists) + wikiPages()

    fun wikiPages(): List<Path> =
        if (Files.isDirectory(wikiDir)) Files.list(wikiDir).use { stream -> stream.filter { it.toString().endsWith(".md") }.sorted().toList() } else emptyList()

    /** The targets of the links in a file, with the line they stand on; fenced code and inline code are skipped. */
    fun linksOf(file: Path): List<Pair<Int, String>> {
        val found = ArrayList<Pair<Int, String>>()
        var fenced = false
        Files.readAllLines(file).forEachIndexed { index, line ->
            if (line.trimStart().startsWith("```")) {
                fenced = !fenced
            } else if (!fenced) {
                for (match in LINK.findAll(line.replace(INLINE_CODE, ""))) found += (index + 1) to match.groupValues[1]
            }
        }
        return found
    }

    private fun check(from: Path, target: String): String? {
        val absolute = ABSOLUTE.matchEntire(target)
        if (absolute != null) return checkAbsolute(absolute.groupValues[1], absolute.groupValues[2])
        if (target.startsWith("http://") || target.startsWith("https://") || target.startsWith("mailto:")) return null

        val path = target.substringBefore('#')
        val anchor = target.substringAfter('#', "")
        val file = if (path.isEmpty()) from else from.parent.resolve(path).normalize()
        if (!Files.exists(file)) return "no such file"
        return anchorProblem(file, anchor)
    }

    private fun checkAbsolute(path: String, anchor: String): String? = when {
        path.isEmpty() -> anchorProblem(root.resolve("README.md"), anchor, extra = "readme")
        path == "wiki" -> anchorProblem(wikiDir.resolve("Home.md"), anchor)
        path.startsWith("wiki/") -> {
            val page = wikiDir.resolve(path.removePrefix("wiki/") + ".md")
            if (Files.exists(page)) anchorProblem(page, anchor) else "no wiki page ${page.fileName} in docs/wiki"
        }
        path.startsWith("blob/master/") -> {
            val file = root.resolve(path.removePrefix("blob/master/"))
            if (Files.exists(file)) anchorProblem(file, anchor) else "no such file in the repository"
        }
        else -> null
    }

    private fun anchorProblem(file: Path, anchor: String, extra: String? = null): String? {
        if (anchor.isEmpty() || anchor == extra) return null
        if (!file.toString().endsWith(".md")) return "anchor on a file that is not markdown"
        return if (anchor in headingsOf(file)) null else "no heading '#$anchor' in ${file.fileName}"
    }

    private fun headingsOf(file: Path): Set<String> = headings.getOrPut(file) {
        val seen = HashMap<String, Int>()
        val slugs = LinkedHashSet<String>()
        var fenced = false
        for (line in Files.readAllLines(file)) {
            if (line.trimStart().startsWith("```")) {
                fenced = !fenced
                continue
            }
            val title = HEADING.matchEntire(line)?.groupValues?.get(1)?.takeUnless { fenced } ?: continue
            val slug = slug(title)
            val count = (seen[slug] ?: 0) + 1
            seen[slug] = count
            slugs += if (count == 1) slug else "$slug-${count - 1}"
        }
        slugs
    }

    internal companion object {
        private val LINK = Regex("""\]\(([^)\s]+)\)""")
        private val INLINE_CODE = Regex("`[^`]*`")
        private val HEADING = Regex("""^#{1,6}\s+(.+?)\s*#*$""")
        private val ABSOLUTE = Regex("""^https://github\.com/Aquatic-gg/TestImpact(?:/([^#]*))?(?:#(.*))?$""")

        /** The id GitHub gives a heading: lower case, formatting and punctuation dropped, spaces as hyphens. */
        fun slug(title: String): String = title
            .replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1")
            .replace("`", "")
            .lowercase()
            .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
            .replace(' ', '-')
    }
}
