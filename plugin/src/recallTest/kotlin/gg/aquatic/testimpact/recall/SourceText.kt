package gg.aquatic.testimpact.recall

/** A source or resource file split into lines with their original line endings, so one line can be rewritten byte-exactly. */
internal class SourceText private constructor(
    val language: Language,
    val lines: List<String>,
    private val endings: List<String>,
) {
    /** Same length as [lines]; string and comment contents are blanked so structure can be matched without false hits. */
    val code: List<String> = if (language.isCode) blank(lines) else lines

    enum class Language(val isCode: Boolean) {
        KOTLIN(true),
        JAVA(true),
        PROPERTIES(false),
        YAML(false),
        JSON(false),
        TEXT(false),
    }

    fun replaceLine(index: Int, replacement: String): String = buildString {
        for (i in lines.indices) {
            append(if (i == index) replacement else lines[i])
            append(endings[i])
        }
    }

    companion object {
        private val LINE_END = Regex("\r\n|\n|\r")
        private val RESOURCE_LANGUAGES = mapOf(
            "properties" to Language.PROPERTIES,
            "yml" to Language.YAML,
            "yaml" to Language.YAML,
            "json" to Language.JSON,
            "txt" to Language.TEXT,
        )

        private val SCENARIO_MARK = Regex("""(?m)^\s*#\s*recall-scenario:""")

        /** Whether a file of this name can be a resource of the corpus outside `src`; its content must still carry the marker. */
        fun isResourceName(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in RESOURCE_LANGUAGES

        /**
         * Null when [path] is not a mutable file: code under `src/main` or `src/testFixtures`, resources under
         * `src/main/resources`, or a resource anywhere that marks itself with a `# recall-scenario:` line (a file a build
         * copies onto the classpath from outside the resource folders).
         */
        fun parse(path: String, content: String): SourceText? {
            val language = languageOf(path, content) ?: return null
            val lines = ArrayList<String>()
            val endings = ArrayList<String>()
            var start = 0
            for (match in LINE_END.findAll(content)) {
                lines += content.substring(start, match.range.first)
                endings += match.value
                start = match.range.last + 1
            }
            lines += content.substring(start)
            endings += ""
            return SourceText(language, lines, endings)
        }

        private fun languageOf(path: String, content: String): Language? {
            val extension = path.substringAfterLast('.', "").lowercase()
            val rooted = "/$path"
            return when {
                extension == "kt" && inCodeRoot(rooted) -> Language.KOTLIN
                extension == "java" && inCodeRoot(rooted) -> Language.JAVA
                "/src/main/resources/" in rooted || SCENARIO_MARK.containsMatchIn(content) -> RESOURCE_LANGUAGES[extension]
                else -> null
            }
        }

        private fun inCodeRoot(rooted: String): Boolean = "/src/main/" in rooted || "/src/testFixtures/" in rooted

        private fun blank(lines: List<String>): List<String> {
            var block = false
            var raw = false
            return lines.map { line ->
                val out = CharArray(line.length) { ' ' }
                var i = 0
                while (i < line.length) {
                    val c = line[i]
                    when {
                        block -> if (line.startsWith("*/", i)) {
                            block = false
                            i += 2
                            continue
                        }
                        raw -> if (line.startsWith("\"\"\"", i)) {
                            raw = false
                            i += 3
                            continue
                        }
                        line.startsWith("//", i) -> break
                        line.startsWith("/*", i) -> {
                            block = true
                            i += 2
                            continue
                        }
                        line.startsWith("\"\"\"", i) -> {
                            raw = true
                            i += 3
                            continue
                        }
                        c == '"' || c == '\'' -> {
                            out[i] = c
                            var j = i + 1
                            while (j < line.length && line[j] != c) j += if (line[j] == '\\') 2 else 1
                            if (j < line.length) out[j] = c
                            i = j + 1
                            continue
                        }
                        else -> out[i] = c
                    }
                    i++
                }
                String(out)
            }
        }
    }
}
