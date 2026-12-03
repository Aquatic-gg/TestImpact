package gg.aquatic.testimpact.fallback

/**
 * Whether a build-logic source holds state that lives once per build JVM: one project's script writes it, another
 * project's script reads it, and nothing names the other project. Build logic is loaded once for every project that
 * applies it, so a mutable singleton there is shared by all of them. An allowlist, as in [ProjectAccess]: a form this
 * does not know counts.
 *
 * - Kotlin: a property at the top level of a `.kt` file, or in the body of an `object`, a `companion object` or an
 *   `enum class`, counts unless it is a `const val`, an extension `val`, a `val` with a getter and no initializer, or a
 *   `val` set to a plain literal. The body of an enum entry is such a body too, and a property in the primary
 *   constructor of an `enum class` counts unless it is a `val` of a primitive type or `String`. A top-level property
 *   of a script (`.kts`) belongs to the script instance of one project and does not count.
 * - Java and Groovy: a `static` field counts unless it is `final` and set to a plain literal; so does an instance
 *   field of an `enum`, of the body of one of its constants and of a class annotated `@Singleton`, see
 *   [JvmSingletons].
 *
 * Pure text, no Gradle model.
 */
internal object GlobalState {
    /** What an open bracket holds: the body of a singleton, of an enum, the constructor of an enum, or anything else. */
    private enum class Scope { OTHER, SINGLETON, ENUM, ENUM_CONSTRUCTOR }

    private val PROPERTY = Regex("""(?:val|var)\s""")
    /** The header of a singleton body; an object expression (`object : Runnable`) has no name and makes instances. */
    private val SINGLETON = Regex("""\b(?:companion\s+object\b|object\s+\w)""")
    private val ENUM = Regex("""\benum\s+class\s""")

    /** What the header of a member of an enum body holds; a block without one is the body of an entry. */
    private val MEMBER = Regex("""\b(?:fun|class|interface|object|init|constructor|get|set|val|var|typealias)\b""")
    private val QUOTED = Regex(""""[^"\n]*"""")
    private val VALUE_PARAMETER =Regex("""val\s+\w+\s*:\s*(?:Int|Long|Short|Byte|Double|Float|Boolean|Char|String)\??\s*[,)=\n]""")
    private val CONST = Regex("""\bconst\s""")
    private val EXTENSION = Regex("""val\s+(?:<[^>]*>\s*)?[\w<>?, ]*\.\s*\w+\s*(?:[:=\n]|get\b)""")
    private val GETTER = Regex("""val\s+\w+\s*(?::[^=\n]+)?\s*get\s*\(""")
    private const val LITERAL = """(?:"[^"$\\\n]*"|'[^'\\\n]*'|-?\d[\w.]*|true|false|null)"""

    /** A plain literal, or a logger: the usual immutable value of a singleton. */
    private const val IMMUTABLE = """(?:$LITERAL|[\w.]*getLogger\s*\([^)\n]*\))"""
    private val LITERAL_VAL = Regex("""val\s+\w+\s*(?::\s*[\w.?]+\s*)?=\s*$IMMUTABLE\s*;?\s*(?:\n|$)""")
    private val STATIC = Regex("""\bstatic\s""")
    private val FINAL = Regex("""\bfinal\s""")
    private val TYPE = Regex("""^static\s+(?:\w+\s+)*?(?:class|interface|enum|record|@interface)\s""")
    private val LITERAL_FIELD = Regex("""=\s*$IMMUTABLE\s*;?\s*$""")
    private val JVM_SOURCES = setOf("java", "groovy", "gradle")
    private const val TRIPLE = "\"\"\""

    /** @param path repo-relative path of the source, which tells its language. */
    fun holds(path: String, text: String): Boolean {
        val code = ProjectAccess.withoutComments(text)
        return when {
            path.endsWith(".kts") -> kotlinState(code, topLevel = false)
            path.endsWith(".kt") -> kotlinState(code, topLevel = true)
            path.substringAfterLast('.') in JVM_SOURCES -> staticState(code) || JvmSingletons.hold(code, groovy = !path.endsWith(".java"))
            else -> false
        }
    }

    /** One entry per open bracket, see [Scope]. */
    private fun kotlinState(code: String, topLevel: Boolean): Boolean {
        val scopes = ArrayList<Scope>()
        var statement = 0
        var at = 0
        while (at < code.length) {
            val c = code[at]
            when {
                code.startsWith(TRIPLE, at) -> {
                    val end = code.indexOf(TRIPLE, at + TRIPLE.length)
                    at = if (end < 0) code.length else end + TRIPLE.length
                    continue
                }
                c == '"' || c == '\'' -> {
                    at = quoteEnd(code, at)
                    continue
                }
                c == '{' -> {
                    val header = code.substring(statement, at)
                    scopes += when {
                        ENUM.containsMatchIn(header) -> Scope.ENUM
                        SINGLETON.containsMatchIn(header) -> Scope.SINGLETON
                        scopes.lastOrNull() == Scope.ENUM && !MEMBER.containsMatchIn(QUOTED.replace(header, "")) -> Scope.SINGLETON
                        else -> Scope.OTHER
                    }
                    statement = at + 1
                }
                c == '(' -> scopes += if (ENUM.containsMatchIn(code.substring(statement, at))) Scope.ENUM_CONSTRUCTOR else Scope.OTHER
                c == '[' -> scopes += Scope.OTHER
                c == '}' || c == ')' || c == ']' -> {
                    if (scopes.isNotEmpty()) scopes.removeAt(scopes.size - 1)
                    if (c == '}') statement = at + 1
                }
                c == ';' -> statement = at + 1
                c == 'v' && PROPERTY.matchesAt(code, at) && (at == 0 || !isNamePart(code[at - 1])) -> {
                    val free = when (scopes.lastOrNull()) {
                        null -> !topLevel || allowed(code, at)
                        Scope.OTHER -> true
                        Scope.ENUM_CONSTRUCTOR -> VALUE_PARAMETER.matchesAt(code, at)
                        Scope.SINGLETON, Scope.ENUM -> allowed(code, at)
                    }
                    if (!free) return true
                }
            }
            at++
        }
        return false
    }

    private fun allowed(code: String, at: Int): Boolean {
        if (code.startsWith("var", at)) return false
        val modifiers = code.substring(code.lastIndexOf('\n', at - 1) + 1, at)
        return CONST.containsMatchIn(modifiers) || EXTENSION.matchesAt(code, at) || GETTER.matchesAt(code, at) ||
            LITERAL_VAL.matchesAt(code, at)
    }

    /** A `static` declaration is a field when an initializer, a `;` or the line end comes before a body or a parameter list. */
    private fun staticState(code: String): Boolean = code.split('\n').any { line ->
        val trimmed = line.trim()
        if (trimmed.startsWith("import ")) return@any false
        val static = STATIC.find(trimmed) ?: return@any false
        val rest = trimmed.substring(static.range.first)
        val stop = rest.indexOfFirst { it in "({=;" }
        if ((stop >= 0 && rest[stop] in "({") || TYPE.containsMatchIn(rest)) return@any false
        !(FINAL.containsMatchIn(rest) && LITERAL_FIELD.containsMatchIn(rest))
    }

    private fun quoteEnd(code: String, from: Int): Int {
        val quote = code[from]
        var at = from + 1
        while (at < code.length && code[at] != quote && code[at] != '\n') {
            if (code[at] == '\\') at++
            at++
        }
        return at + 1
    }

    private fun isNamePart(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '.' || c == '`'
}
