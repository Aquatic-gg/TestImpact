package gg.aquatic.testimpact.recall

/** A source or resource file split into lines with their original line endings, so one line can be rewritten byte-exactly. */
internal class SourceText private constructor(
    val language: Language,
    val lines: List<String>,
    private val endings: List<String>,
    /** True for a data file that is no classpath resource: it lies in a source set but outside a `resources` folder. */
    val isDataFile: Boolean,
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
        GRADLE(false),
        CONVENTION_SCRIPT(false),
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
        private val DATA_LANGUAGES = RESOURCE_LANGUAGES - setOf("properties", "yml", "yaml") + mapOf(
            "md" to Language.TEXT,
            "adoc" to Language.TEXT,
            "rst" to Language.TEXT,
            "csv" to Language.TEXT,
        )
        private const val SCRIPT_MARKER = "recall-mutant"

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
            return SourceText(language, lines, endings, isDataFile(path, content, language))
        }

        private fun isDataFile(path: String, content: String, language: Language): Boolean =
            !language.isCode && language != Language.GRADLE && language != Language.CONVENTION_SCRIPT && !isResource("/$path", content)

        private fun isResource(rooted: String, content: String): Boolean =
            "/src/main/resources/" in rooted || SCENARIO_MARK.containsMatchIn(content)

        private fun languageOf(path: String, content: String): Language? {
            val extension = path.substringAfterLast('.', "").lowercase()
            val rooted = "/$path"
            return when {
                extension == "kt" && inCodeRoot(rooted) -> Language.KOTLIN
                extension == "java" && inCodeRoot(rooted) -> Language.JAVA
                path.endsWith(".gradle.kts") -> if (SCRIPT_MARKER in content) Language.GRADLE else null
                path.endsWith(".gradle") && (rooted.startsWith("/gradle/") || "/build-logic/" in rooted) ->
                    if (SCRIPT_MARKER in content) Language.CONVENTION_SCRIPT else null
                isResource(rooted, content) -> RESOURCE_LANGUAGES[extension]
                extension == "api" && isAbiDump(rooted) -> Language.TEXT
                "/src/" in rooted && "/resources/" !in rooted -> DATA_LANGUAGES[extension]
                else -> null
            }
        }

        /** An API dump the way the plugin names it: `<module>/api/x.api` or `<module>/api/<target>/x.api`, outside any `src` folder. */
        private fun isAbiDump(rooted: String): Boolean {
            val folders = rooted.split('/').dropLast(1).filter { it.isNotEmpty() }
            return "src" !in folders && ("api" == folders.lastOrNull() || "api" == folders.getOrNull(folders.size - 2))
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
