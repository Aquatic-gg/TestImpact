package gg.aquatic.testimpact.fallback

/**
 * Widen-only text check on a changed precompiled script plugin: it never narrows a run, it only finds the scripts that
 * may reach beyond the projects applying them. A hit keeps every task a full run.
 */
internal object LogicEscape {
    // Case-insensitive: plugin DSLs spell the same reach in their own case, such as Kover's `merge { allProjects() }`.
    private val TOKENS: List<Pair<String, Regex>> = listOf(
        "rootProject" to Regex("""\b(?:rootProject|getRootProject)\b"""),
        "parent" to Regex("""\b(?:parent|getParent)\b"""),
        "allprojects" to Regex("""\b(?:allprojects|getAllprojects)\b"""),
        "subprojects" to Regex("""\b(?:subprojects|getSubprojects)\b"""),
        "childProjects" to Regex("""\b(?:childProjects|getChildProjects)\b"""),
        "project(" to Regex("""\b(?:project|getProject)\s*\(|\bproject\s+['"]"""),
        "findProject" to Regex("""\bfindProject\b"""),
        "getByPath" to Regex("""\b(?:getByPath|findByPath)\b"""),
        "allTasks" to Regex("""\b(?:allTasks|getAllTasks|tasksByName|getTasksByName)\b"""),
        "evaluationDependsOn" to Regex("""\bevaluationDependsOn(?:Children)?\b"""),
        "gradle" to Regex("""\b(?:gradle|getGradle)\b"""),
        "settings" to Regex("""\b(?:settings|getSettings)\b"""),
        "System." to Regex("""\bSystem\s*\."""),
        "sharedServices" to Regex("""\b(?:sharedServices|getSharedServices)\b"""),
        "registerIfAbsent" to Regex("""\bregisterIfAbsent\b"""),
        "apply(from" to Regex("""\bapply\s*\(?\s*from\b"""),
        "Class.forName" to Regex("""\bClass\s*\.\s*forName\b"""),
        "extra" to Regex("""\b(?:ext|extra|extraProperties|getExtraProperties)\b"""),
        "spread" to Regex("""\*\s*\."""),
        "rootDir" to Regex("""\b(?:rootDir|getRootDir)\b"""),
    ).map { (name, pattern) -> name to Regex(pattern.pattern, RegexOption.IGNORE_CASE) }
    private val IMPORT = Regex("""(?m)^[ \t]*(?:import|package)[ \t].*$""")
    private val APPLY = Regex("""\bapply\b""")
    private val PLUGINS_BLOCK = Regex("""\bplugins\s*\{""")
    private val PLUGIN_ARGUMENT = Regex("""^(?:plugin\s*[=:]\s*)?""")
    private val CLASS_LITERAL = Regex("""^[\w.]+(?:::class(?:\.java)?|\.class)\s*(?:[,)]|$)""")
    private val COMPUTED = Regex("""[$+]|\?:""")
    private val FUNCTION = Regex("""\bfun\b([^(\n=]*)\(""")
    private val PROPERTY = Regex("""\b(?:val|var)\b([^=:(\n{]*)""")
    private val TYPE = Regex("""\b(?:class|object|interface|typealias|trait|enum|record)\b[ \t]+`?(?!(?:class|interface)\b)([A-Za-z_]\w*)""")
    private val TYPE_OR_DEF = Regex("""\b(?:class|object|interface|typealias|trait|enum|record|def)\b[ \t]+`?(?!(?:class|interface)\b)([A-Za-z_]\w*)""")
    // Runs on the code without its generic groups; a bracket left unpaired there stays matchable as part of the prefix or the type.
    private val TYPED_METHOD = Regex(
        """(?m)^[ \t]*+(?:(?:public|private|protected|static|final|synchronized|abstract|native|default)[ \t]++""" +
            """|def[ \t]++(?=[\w.]++(?:\[\])*+[ \t]++[A-Za-z_])""" +
            """|@[\w.]++(?:\([^)\n]*+\))?+[ \t]++|[<>]++[ \t]*+)*""" +
            """(?!(?:return|new|else|throw|case|yield|assert)\b)[\w.<>]++(?:\[\])*+[ \t]++([A-Za-z_]\w*)[ \t]*+\(""",
    )
    private val REGISTRATION = Regex("""\b(?:extensions|getExtensions\s*\(\s*\))\s*\.\s*(?:create|add|register)\b(?:\s*<[^\n(]*?>)?""")
    private val NAME_LITERAL = Regex("""["']([A-Za-z_]\w*)["']""")
    private val GENERICS = Regex("""<[^<>]*>""")
    private val WHITESPACE = Regex("""\s+""")
    private val LAST_IDENTIFIER = Regex("""([A-Za-z_]\w*)`?\s*$""")
    private val IDENTIFIER = Regex("""[A-Za-z_]\w*""")
    private val SOURCE_EXTENSIONS = setOf("kt", "java", "groovy")
    private val SCRIPT_EXTENSIONS = setOf("kts", "gradle")
    private const val MAX_SOURCES = 2000
    private const val MAX_LINE = 2000

    private fun hasLongLine(text: String): Boolean {
        var run = 0
        for (char in text) {
            if (char == '\n') run = 0 else if (++run > MAX_LINE) return true
        }
        return false
    }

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
        if (sides.any(::hasLongLine)) return "the script has a line longer than $MAX_LINE characters"
        for (side in sides) token(side)?.let { return "the script uses `$it`" }
        val calls = sides.map(::applyCalls)
        if (calls.any { list -> list.any { it.computed } }) return "the script applies a plugin by a value it computes"
        if (applications(before, calls[0]) != applications(after, calls[1])) return "the script changes its plugin applications"
        return helperReach(changedPath, sides, texts)
    }

    private fun code(text: String): String = IMPORT.replace(text, "")

    private fun token(text: String): String? = tokenOfCode(code(text))

    private fun tokenOfCode(code: String): String? = TOKENS.firstOrNull { (_, pattern) -> pattern.containsMatchIn(code) }?.first

    /**
     * Follows the calls from the script to the other logic sources, however deep: a source that uses a token, or names
     * a flagged name, is flagged itself. A flagged source flags the names it declares, the extensions it registers and
     * the logic types it reads, since data written into those steers its reach. Other scripts declare nothing callable,
     * so they only pass on their extensions and the types they read. Names are matched as words, so an overload, a
     * receiver form or a method of another type with the same name counts too, which only widens the result. Used names
     * come from the whole text: an import alias or a static import names the helper only there.
     */
    private fun helperReach(changedPath: String, sides: List<String>, texts: Map<String, String>): String? {
        val sources = texts.filter { (path, _) ->
            path != changedPath && path.substringAfterLast('.').let { it in SOURCE_EXTENSIONS || it in SCRIPT_EXTENSIONS }
        }
        if (sources.size > MAX_SOURCES) return "the build logic has more than $MAX_SOURCES sources to follow"
        sources.entries.firstOrNull { hasLongLine(it.value) }?.let {
            return "${it.key} has a line longer than $MAX_LINE characters"
        }
        val codes = sources.mapValues { code(it.value) }
        val words = sources.mapValues { identifiers(it.value) }
        val types = codes.values.flatMapTo(HashSet()) { code -> TYPE.findAll(code).map { it.groupValues[1] } }
        val reasons = HashMap<String, String>()
        val tainted = HashSet<String>()
        var unnamed: String? = null
        fun taint(path: String, why: String): Boolean {
            if (!tainted.add(path)) return false
            val code = codes.getValue(path)
            val origin = "$path, which $why"
            if (path.substringAfterLast('.') in SOURCE_EXTENSIONS) {
                for (name in declared(path, code)) reasons.putIfAbsent(name, "of $origin")
            }
            val registered = registered(code)
            if (registered == null) unnamed = unnamed ?: origin
            for (name in registered.orEmpty()) reasons.putIfAbsent(name, "registered by $origin")
            for (name in words.getValue(path)) if (name in types) reasons.putIfAbsent(name, "read by $origin")
            return true
        }
        for ((path, text) in codes) tokenOfCode(text)?.let { taint(path, "uses `$it`") }
        var progress = tainted.isNotEmpty()
        while (progress) {
            progress = false
            for ((path, names) in words) {
                if (path in tainted) continue
                val name = names.firstOrNull { it in reasons } ?: continue
                if (taint(path, "names `$name`")) progress = true
            }
        }
        unnamed?.let { return "the script may use an extension registered under a computed name by $it" }
        if (reasons.isEmpty()) return null
        val used = sides.flatMapTo(HashSet()) { identifiers(it) }
        val name = reasons.keys.filter { it in used }.minOrNull() ?: return null
        return "the script uses `$name` ${reasons.getValue(name)}"
    }

    /** The names a source registers extensions under, null when one of them is not a literal. */
    private fun registered(code: String): Set<String>? {
        val names = HashSet<String>()
        for (match in REGISTRATION.findAll(code)) {
            var index = match.range.last + 1
            while (index < code.length && (code[index] == ' ' || code[index] == '\t')) index++
            val arguments = if (index < code.length && code[index] == '(') {
                code.substring(index + 1, closing(code, index))
            } else {
                code.substring(index, lineEnd(code, index))
            }
            val found = NAME_LITERAL.findAll(arguments).map { it.groupValues[1] }.toList()
            if (found.isEmpty() || COMPUTED.containsMatchIn(arguments)) return null
            names += found
        }
        return names
    }

    private fun identifiers(code: String): Set<String> = IDENTIFIER.findAll(code).mapTo(HashSet()) { it.value }

    /** What a source gives a name others can call: functions and properties (the name behind a receiver), types, typed methods, the file. */
    private fun declared(path: String, code: String): Set<String> {
        val names = LinkedHashSet<String>()
        val last = { head: String -> LAST_IDENTIFIER.find(head.trimEnd())?.let { names += it.groupValues[1] } }
        for (match in FUNCTION.findAll(code)) last(match.groupValues[1])
        for (match in PROPERTY.findAll(code)) {
            var head = match.groupValues[1]
            while (true) {
                val plain = GENERICS.replace(head, "")
                if (plain == head) break
                head = plain
            }
            last(head.trim().split(WHITESPACE).first())
        }
        for (match in TYPE_OR_DEF.findAll(code)) names += match.groupValues[1]
        for (match in TYPED_METHOD.findAll(withoutGenerics(code))) names += match.groupValues[1]
        val file = path.substringAfterLast('/').substringBefore('.')
        names += file
        names += file + "Kt"
        return names
    }

    /**
     * The code as removing every `<[^<>\n(]*>` group until none is left would leave it, innermost first, so generics of
     * any depth vanish; one pass, a `>` closes the nearest `<` after the last `(` or line break.
     */
    private fun withoutGenerics(code: String): String {
        val result = StringBuilder(code.length)
        val opens = ArrayList<Int>()
        for (char in code) {
            when {
                char == '<' -> {
                    opens += result.length
                    result.append(char)
                }
                char == '>' && opens.isNotEmpty() -> result.setLength(opens.removeAt(opens.lastIndex))
                else -> {
                    if (char == '(' || char == '\n') opens.clear()
                    result.append(char)
                }
            }
        }
        return result.toString()
    }

    private class Application(val span: String, val computed: Boolean)

    /** Every `apply` of a text, with its line up to the end of its arguments. */
    private fun applyCalls(text: String): List<Application> {
        val result = ArrayList<Application>()
        for (match in APPLY.findAll(text)) {
            val lineStart = text.lastIndexOf('\n', match.range.first) + 1
            var index = match.range.last + 1
            while (index < text.length && text[index].isWhitespace()) index++
            var argument: String? = null
            val end: Int
            when {
                index >= text.length -> end = text.length
                text[index] == '(' -> {
                    val close = closing(text, index)
                    argument = text.substring(index + 1, close)
                    end = minOf(close + 1, text.length)
                }
                text[index] == '{' || text[index] == '<' -> end = lineEnd(text, index)
                else -> {
                    end = lineEnd(text, index)
                    argument = text.substring(index, end)
                }
            }
            result += Application(text.substring(lineStart, end), argument != null && computed(argument))
        }
        return result
    }

    /** Whether the plugin an `apply` names comes from something other than a literal string or class literal. */
    private fun computed(argument: String): Boolean {
        val trimmed = argument.trim()
        if (trimmed.isEmpty()) return false
        val body = PLUGIN_ARGUMENT.replaceFirst(trimmed, "")
        if (COMPUTED.containsMatchIn(body)) return true
        return !(body.startsWith('"') || body.startsWith('\'') || CLASS_LITERAL.containsMatchIn(body))
    }

    private fun closing(text: String, open: Int): Int {
        var depth = 0
        var index = open
        while (index < text.length) {
            when (text[index]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return index
            }
            index++
        }
        return text.length
    }

    /** The end of the line at [from], and of the lines that follow while one ends in a comma. */
    private fun lineEnd(text: String, from: Int): Int {
        var start = from
        while (true) {
            val newline = text.indexOf('\n', start)
            if (newline < 0) return text.length
            if (!text.substring(start, newline).trimEnd().endsWith(',')) return newline
            start = newline + 1
        }
    }

    /** The `plugins {}` entries and every `apply` with its line, without whitespace. */
    private fun applications(text: String, calls: List<Application>): Set<String> {
        val result = LinkedHashSet<String>()
        for (call in calls) result += squeeze(call.span)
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
