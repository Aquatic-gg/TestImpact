package gg.aquatic.testimpact.fallback

/**
 * Whether a Java or Groovy source holds an instance field on an instance that lives once per build JVM: a constant of
 * an `enum`, also in the body of one constant, or a class annotated `@Singleton`. Such a field counts unless it is
 * `final` and either set to a plain literal or of a primitive, boxed or `String` type; a `static` one is left to
 * [GlobalState]. An allowlist: in such a body every statement that is no method, no type and no constant counts once
 * it has the shape of a declaration. Pure text.
 */
internal object JvmSingletons {
    /** What an open brace holds: the constants of an enum, the members of a singleton, or anything else. */
    private enum class Scope { OTHER, CONSTANTS, MEMBERS }

    private val ENUM = Regex("""(?<![\w.@$])enum\s+\w""")
    private val SINGLETON = Regex("""@(?:[\w.]+\.)?Singleton\b""")
    private val CLASS = Regex("""\bclass\s+\w""")
    private val ANNOTATION = Regex("""@[\w.]+(?:\(\))?""")
    private val CONSTANT_LIST = Regex("""^,?\s*(?:\w+(?:\(\))?(?:\s*,\s*\w+(?:\(\))?)*\s*,?)?$""")
    private val DECLARATION = Regex("""^[\w.<>\[\]?,&\s]*[\w>\]]\s+\w+$""")
    private val EXCLUDED = Regex("""\b(?:static|class|interface|enum|record|trait|return|throw|import|package|new|assert)\b""")
    private val FINAL = Regex("""\bfinal\b""")
    private val IMMUTABLE_TYPE = Regex(
        """\b(?:int|long|short|byte|double|float|boolean|char|String|Integer|Long|Short|Byte|Double|Float|Boolean|Character)\s+\w+$""",
    )

    /** A plain literal, or a logger, as [GlobalState] reads it; a string is one quote here and arguments are dropped. */
    private val IMMUTABLE_VALUE = Regex("""^\s*(?:"|-?\d[\w.]*|true|false|null|[\w.]*getLogger\(\))\s*$""")
    private val TRIPLES = listOf("\"\"\"", "'''")
    private const val STRING = '"'

    /**
     * @param code the source without its comment lines.
     * @param groovy whether a line end closes a statement.
     */
    fun hold(code: String, groovy: Boolean): Boolean {
        val scopes = ArrayList<Scope>()
        // The statement at hand without what its strings, parentheses and brackets hold.
        val flat = StringBuilder()
        var nesting = 0
        var at = 0
        while (at < code.length) {
            val c = code[at]
            val triple = if (c == '"' || c == '\'') TRIPLES.firstOrNull { code.startsWith(it, at) } else null
            when {
                code.startsWith("//", at) -> {
                    at = code.indexOf('\n', at).let { if (it < 0) code.length else it }
                    continue
                }
                code.startsWith("/*", at) -> {
                    at = code.indexOf("*/", at + 2).let { if (it < 0) code.length else it + 2 }
                    continue
                }
                triple != null -> {
                    at = code.indexOf(triple, at + triple.length).let { if (it < 0) code.length else it + triple.length }
                    if (nesting == 0) flat.append(STRING)
                    continue
                }
                c == '"' || c == '\'' -> {
                    at = quoteEnd(code, at)
                    if (nesting == 0) flat.append(STRING)
                    continue
                }
                c == '(' || c == '[' -> {
                    if (nesting == 0) flat.append(c)
                    nesting++
                }
                c == ')' || c == ']' -> {
                    if (nesting > 0) nesting--
                    if (nesting == 0) flat.append(c)
                }
                nesting > 0 -> Unit
                c == '{' -> {
                    val statement = flat.toString()
                    val current = scopes.lastOrNull()
                    // A field set to an array, an anonymous class or a closure.
                    if (current == Scope.MEMBERS && '=' in statement && isState(statement)) return true
                    scopes += when {
                        ENUM.containsMatchIn(statement) -> Scope.CONSTANTS
                        SINGLETON.containsMatchIn(statement) && CLASS.containsMatchIn(statement) -> Scope.MEMBERS
                        current != Scope.CONSTANTS -> Scope.OTHER
                        CONSTANT_LIST.matches(ANNOTATION.replace(statement, "").trim()) -> Scope.MEMBERS
                        else -> {
                            // Groovy: a method right after the constants, which no `;` ended.
                            scopes[scopes.size - 1] = Scope.MEMBERS
                            Scope.OTHER
                        }
                    }
                    flat.setLength(0)
                }
                c == '}' -> {
                    if (scopes.lastOrNull() == Scope.MEMBERS && isState(flat.toString())) return true
                    if (scopes.isNotEmpty()) scopes.removeAt(scopes.size - 1)
                    flat.setLength(0)
                }
                c == ';' || (c == '\n' && groovy) -> {
                    val statement = flat.toString()
                    val bare = ANNOTATION.replace(statement, "").trim()
                    val scope = scopes.lastOrNull()
                    // Groovy needs no `;` after the constants: the first line that lists none starts the members.
                    val members = scope == Scope.MEMBERS || (scope == Scope.CONSTANTS && (c == ';' || !CONSTANT_LIST.matches(bare)))
                    if (members) {
                        scopes[scopes.size - 1] = Scope.MEMBERS
                        if (isState(statement)) return true
                    }
                    // Outside a singleton a line end closes nothing that matters here, and an annotation on a line
                    // of its own belongs to what the next line declares.
                    val open = c == '\n' && (scope == null || scope == Scope.OTHER || (members && bare.isEmpty()))
                    if (open) flat.append(c) else flat.setLength(0)
                }
                else -> flat.append(c)
            }
            at++
        }
        return false
    }

    /** Whether [statement] declares an instance field that can change, or whose value can. */
    private fun isState(statement: String): Boolean {
        val text = ANNOTATION.replace(statement, " ").trim()
        val declaration = text.substringBefore('=').trim()
        if (!DECLARATION.matches(declaration) || EXCLUDED.containsMatchIn(declaration)) return false
        if (!FINAL.containsMatchIn(declaration)) return true
        if (IMMUTABLE_TYPE.containsMatchIn(declaration)) return false
        return '=' !in text || !IMMUTABLE_VALUE.matches(text.substringAfter('='))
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
}
