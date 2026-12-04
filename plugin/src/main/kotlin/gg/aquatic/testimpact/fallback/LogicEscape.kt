package gg.aquatic.testimpact.fallback

/**
 * Widen-only text check on a changed precompiled script plugin: it never narrows a run, it only finds the scripts that
 * may reach beyond the projects applying them. A hit keeps every task a full run.
 */
internal object LogicEscape {
    private val TOKENS: List<Pair<String, Regex>> = listOf(
        "rootProject" to Regex("""\brootProject\b"""),
        "parent" to Regex("""\bparent\b"""),
        "allprojects" to Regex("""\ballprojects\b"""),
        "subprojects" to Regex("""\bsubprojects\b"""),
        "project(" to Regex("""\bproject\s*\(|\bproject\s+['"]"""),
        "findProject" to Regex("""\bfindProject\b"""),
        "gradle" to Regex("""\b(?:gradle|getGradle)\b"""),
        "settings" to Regex("""\b(?:settings|getSettings)\b"""),
        "System." to Regex("""\bSystem\s*\."""),
        "sharedServices" to Regex("""\bsharedServices\b"""),
        "registerIfAbsent" to Regex("""\bregisterIfAbsent\b"""),
        "apply(from" to Regex("""\bapply\s*\(?\s*from\b"""),
        "Class.forName" to Regex("""\bClass\s*\.\s*forName\b"""),
        "extra" to Regex("""\b(?:ext|extra|extraProperties)\b"""),
        "spread" to Regex("""\*\s*\."""),
        "rootDir" to Regex("""\brootDir\b"""),
    )
    private val IMPORT = Regex("""(?m)^[ \t]*(?:import|package)[ \t].*$""")
    private val APPLICATION = Regex("""(?m)^.*\bapply\b.*$""")
    private val PLUGINS_BLOCK = Regex("""\bplugins\s*\{""")
    private val DECLARATION = Regex(
        """(?m)^[ \t]*(?:(?:public|internal|private|protected|open|abstract|data|sealed|inline|enum|annotation|const|final|static|override|suspend)[ \t]+)*""" +
            """(?:fun(?:[ \t]*<[^>]*>)?(?:[ \t]+[\w.<>?]+\.)?|val|var|class|object|interface|typealias|def)[ \t]+`?([A-Za-z_]\w*)""",
    )
    private val SOURCE_EXTENSIONS = setOf("kt", "java", "groovy")

    /**
     * @param changedPath repo-relative path of the changed script.
     * @param before text of the script at the base, null when it cannot be read.
     * @param after text of the script at HEAD, null when it cannot be read.
     * @return what lets the script reach beyond its applying projects, null when nothing does.
     */
    fun escapes(changedPath: String, before: String?, after: String?, logic: LogicSources): String? {
        val texts = logic.texts ?: return "the logic sources could not be read"
        if (before == null || after == null) return "the script could not be read on one side"
        val sides = listOf(before, after)
        for (side in sides) token(side)?.let { return "the script uses `$it`" }
        if (applications(before) != applications(after)) return "the script changes its plugin applications"
        val others = texts.filter { (path, _) -> path != changedPath && path.substringAfterLast('.') in SOURCE_EXTENSIONS }
        for ((path, text) in others) {
            val hit = token(text) ?: continue
            for (name in declared(text)) {
                val call = Regex("""\b${Regex.escape(name)}\b""")
                if (sides.any { call.containsMatchIn(code(it)) }) return "the script calls `$name` of $path, which uses `$hit`"
            }
        }
        return null
    }

    private fun code(text: String): String = IMPORT.replace(text, "")

    private fun token(text: String): String? {
        val code = code(text)
        return TOKENS.firstOrNull { (_, pattern) -> pattern.containsMatchIn(code) }?.first
    }

    private fun declared(text: String): Set<String> = DECLARATION.findAll(code(text)).map { it.groupValues[1] }.toSet()

    /** The `plugins {}` entries and every line that applies a plugin, without whitespace. */
    private fun applications(text: String): Set<String> {
        val result = LinkedHashSet<String>()
        for (match in APPLICATION.findAll(text)) result += squeeze(match.value)
        for (start in PLUGINS_BLOCK.findAll(text)) {
            var depth = 1
            var index = start.range.last + 1
            val begin = index
            while (index < text.length && depth > 0) {
                when (text[index]) {
                    '{' -> depth++
                    '}' -> depth--
                }
                index++
            }
            val end = if (depth == 0) index - 1 else text.length
            for (line in text.substring(begin, end).lines()) {
                val entry = squeeze(line.substringBefore("//"))
                if (entry.isNotEmpty()) result += entry
            }
        }
        return result
    }

    private fun squeeze(text: String): String = text.filterNot { it.isWhitespace() }
}
