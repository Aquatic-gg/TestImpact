package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.recall.SourceText.Language

/**
 * Finds and applies single-line mutants without a parser. A line that is not recognised is skipped; a mutant that still does
 * not compile is counted as stillborn by the harness, never as a miss.
 */
internal object SourceMutator {
    private val SCENARIO = Regex("""(?m)^\s*(?://|#)\s*recall-scenario:\s*(\S+)""")
    private val JAVA_FUNCTION = Regex(
        """^\s*(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|protected|private|static|final|abstract|synchronized|default|native|strictfp)\s+)*""" +
            """(?:<[^>]+>\s+)?([\w.]+(?:<[^>]*>)?(?:\[])*)\s+(\w+)\s*\([^)]*\)\s*(?:throws\s+[\w.,\s]+)?\{\s*$"""
    )
    private val KOTLIN_RETURN_TYPE = Regex("""\)\s*:\s*([\w.<>?,\s]+?)\s*(?:\{|=|$)""")
    private val KOTLIN_EXPRESSION_BODY = Regex("""^\s*(?:[\w@]+\s+)*fun\b.*\)\s*:\s*([\w.<>?]+)\s*=\s*(?!=)(\S.*?)\s*$""")
    private val JAVA_RETURN = Regex("""^\s*return\s+(\S.*?)\s*;\s*$""")
    private val KOTLIN_RETURN = Regex("""^\s*return\s+(\S.*?)\s*$""")
    private val KOTLIN_CONSTANT = Regex(
        """^\s*(?:[\w@]+\s+)*const\s+val\s+\w+\s*(?::\s*\w+)?\s*=\s*("[^"]*"|-?\d+[lL]?|true|false)\s*$"""
    )
    private val JAVA_CONSTANT = Regex(
        """^\s*(?:[\w@]+\s+)*(?:static\s+final|final\s+static)\s+(?:int|long|short|byte|boolean|String)\s+\w+\s*=\s*""" +
            """("[^"]*"|-?\d+[lL]?|true|false)\s*;\s*$"""
    )
    private val INTEGER = Regex("""(-?\d+)([lL]?)""")
    private val QUOTED = Regex(""""[^"\\]*"""")
    private val CALL_HEAD = Regex("""^[A-Za-z_][\w.?!]*\(""")
    private val YAML_VALUE = Regex("""^\s*(?:-\s+)?["']?[\w.\-]+["']?\s*:\s+(\S.*)$""")
    private val JSON_STRING_VALUE = Regex("""^\s*"[^"]+"\s*:\s*"(.*)"\s*,?\s*$""")
    private val NOT_A_CALL = setOf(
        "return", "if", "while", "for", "when", "throw", "super", "this", "assert", "else", "do", "switch", "catch", "try",
        "synchronized", "new", "yield",
    )
    private val NOT_A_RETURN_TYPE = setOf("return", "new", "else", "throw", "case", "assert", "yield")
    private const val CONTINUATION_ENDS = "(,[&|+-*/=?:.<>"
    private const val MARKER = "recall-mutant"
    private const val DEPENDENCY_MARKER = "recall-mutant-dependency"
    private const val DELETE_CLASS_MARKER = "recall-mutant-delete-class"
    private val CLASS_DECLARATION = Regex("""\b(?:class|object|interface)\s+\w+""")

    /** Every mutant [content] of the file at [path] (relative, `/` or `\` separated) offers, in line then kind order. */
    fun enumerate(path: String, content: String): List<Mutant> {
        val normalized = path.replace('\\', '/')
        val file = SourceText.parse(normalized, content) ?: return emptyList()
        val scenario = SCENARIO.find(content)?.groupValues?.get(1) ?: Mutant.NO_SCENARIO
        return buildList {
            for (index in file.lines.indices) {
                for (kind in MutantKind.entries) {
                    if (mutate(file, index, kind) != null) add(Mutant(kind, normalized, index + 1, scenario))
                }
            }
        }
    }

    /** [content] with [mutant] applied to its line, or null when that line no longer offers the mutant. */
    fun apply(content: String, mutant: Mutant): String? {
        val file = SourceText.parse(mutant.path, content) ?: return null
        val index = mutant.line - 1
        if (index !in file.lines.indices) return null
        val mutated = mutate(file, index, mutant.kind) ?: return null
        return file.replaceLine(index, mutated)
    }

    private fun mutate(file: SourceText, index: Int, kind: MutantKind): String? {
        if (file.language == Language.GRADLE) {
            return when (kind) {
                MutantKind.CHANGE_BUILD_SCRIPT -> changeBuildScript(file, index)
                MutantKind.CHANGE_BUILD_DEPENDENCY -> removeDependency(file, index)
                else -> null
            }
        }
        if (file.language == Language.CONVENTION_SCRIPT) {
            return if (kind == MutantKind.CHANGE_CONVENTION_PLUGIN) changeBuildScript(file, index) else null
        }
        if (!file.language.isCode) {
            val own = if (file.isDataFile) MutantKind.CHANGE_DATA_FILE else MutantKind.CHANGE_RESOURCE
            return if (kind == own) changeResource(file, index) else null
        }
        return when (kind) {
            MutantKind.NEGATE_CONDITION -> if (isOverride(file, index)) null else negateCondition(file, index)
            MutantKind.RETURN_DEFAULT -> if (isOverride(file, index)) null else returnDefault(file, index)
            MutantKind.CHANGE_INHERITED ->
                if (isOverride(file, index)) negateCondition(file, index) ?: returnDefault(file, index) else null
            MutantKind.REMOVE_CALL -> removeCall(file, index)
            MutantKind.CHANGE_CONSTANT -> changeConstant(file, index)
            MutantKind.DELETE_CLASS -> deleteClass(file, index)
            MutantKind.CHANGE_RESOURCE, MutantKind.CHANGE_BUILD_SCRIPT, MutantKind.CHANGE_BUILD_DEPENDENCY,
            MutantKind.CHANGE_DATA_FILE, MutantKind.CHANGE_CONVENTION_PLUGIN -> null
        }
    }

    /** A line with one class declaration and the marker `recall-mutant-delete-class` becomes a comment: the file stays, the class is gone. */
    private fun deleteClass(file: SourceText, index: Int): String? {
        val line = file.lines[index]
        val commentAt = line.indexOf("//")
        if (commentAt < 0 || DELETE_CLASS_MARKER !in line.substring(commentAt)) return null
        val code = line.substring(0, commentAt)
        if (CLASS_DECLARATION.findAll(code).count() != 1) return null
        return line.substring(0, line.length - line.trimStart().length) + "// $DELETE_CLASS_MARKER: removed"
    }

    /** A line marked `recall-mutant-dependency` becomes a comment: the build still configures, the declared dependency is gone. */
    private fun removeDependency(file: SourceText, index: Int): String? {
        val line = file.lines[index]
        val commentAt = line.indexOf("//")
        if (commentAt < 0 || DEPENDENCY_MARKER !in line.substring(commentAt) || line.substring(0, commentAt).isBlank()) return null
        return line.substring(0, line.length - line.trimStart().length) + "// $DEPENDENCY_MARKER: removed"
    }

    /** The last quoted value, else the last integer, of a script line carrying the marker; the marker comment itself is kept. */
    private fun changeBuildScript(file: SourceText, index: Int): String? {
        val line = file.lines[index]
        val commentAt = line.indexOf("//")
        val comment = line.substring(commentAt.coerceAtLeast(0))
        if (commentAt < 0 || MARKER !in comment || DEPENDENCY_MARKER in comment) return null
        val code = line.substring(0, commentAt)
        val quoted = QUOTED.findAll(code).lastOrNull()
        if (quoted != null) {
            val end = quoted.range.last
            return line.substring(0, end) + "#" + line.substring(end)
        }
        val number = INTEGER.findAll(code).lastOrNull() ?: return null
        val value = number.groupValues[1].toLongOrNull() ?: return null
        return line.substring(0, number.range.first) + (value + 1) + number.groupValues[2] + line.substring(number.range.last + 1)
    }

    private fun negateCondition(file: SourceText, index: Int): String? {
        val code = file.code[index]
        val line = file.lines[index]
        var from = 0
        while (true) {
            val at = code.indexOf("if (", from)
            if (at < 0) return null
            if (at > 0 && (code[at - 1].isLetterOrDigit() || code[at - 1] == '_')) {
                from = at + 1
                continue
            }
            val open = at + 3
            val close = matchingParenthesis(code, open) ?: return null
            return line.substring(0, open + 1) + "!(" + line.substring(open + 1, close) + ")" + line.substring(close)
        }
    }

    private fun matchingParenthesis(code: String, open: Int): Int? {
        var depth = 0
        for (i in open until code.length) {
            when (code[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return i
            }
        }
        return null
    }

    private fun returnDefault(file: SourceText, index: Int): String? {
        val code = file.code[index]
        val line = file.lines[index]
        val java = file.language == Language.JAVA
        val body = if (java) null else KOTLIN_EXPRESSION_BODY.find(code)
        val type: String
        val expression: IntRange
        if (body != null) {
            type = body.groupValues[1]
            expression = body.groups[2]?.range ?: return null
        } else {
            val match = (if (java) JAVA_RETURN else KOTLIN_RETURN).find(code) ?: return null
            expression = match.groups[1]?.range ?: return null
            type = enclosingFunction(file, index)?.returnType ?: return null
        }
        val default = defaultFor(type, java) ?: return null
        if (!isComplete(code.substring(expression)) || line.substring(expression).trim() == default) return null
        return line.substring(0, expression.first) + default + line.substring(expression.last + 1)
    }

    private fun defaultFor(type: String, java: Boolean): String? = when {
        !java && type.endsWith("?") -> "null"
        type == "boolean" || type == "Boolean" && !java -> "false"
        type == "int" || type == "short" || type == "byte" -> if (java) "0" else null
        type == "Int" || type == "Short" || type == "Byte" -> if (java) null else "0"
        type == "long" -> if (java) "0L" else null
        type == "Long" -> if (java) null else "0L"
        type == "double" -> if (java) "0.0" else null
        type == "Double" -> if (java) null else "0.0"
        type == "float" -> if (java) "0.0f" else null
        type == "Float" -> if (java) null else "0.0f"
        type == "String" -> "\"\""
        else -> null
    }

    private fun isComplete(expression: String): Boolean {
        var round = 0
        var square = 0
        var curly = 0
        for (c in expression) {
            when (c) {
                '(' -> round++
                ')' -> round--
                '[' -> square++
                ']' -> square--
                '{' -> curly++
                '}' -> curly--
            }
            if (round < 0 || square < 0 || curly < 0) return false
        }
        val trimmed = expression.trimEnd()
        return round == 0 && square == 0 && curly == 0 && trimmed.isNotEmpty() &&
            trimmed.last() !in "&|+-*/,(.:=" && !trimmed.endsWith("?:")
    }

    private class FunctionHeader(val returnType: String?, val override: Boolean)

    private fun isOverride(file: SourceText, index: Int): Boolean =
        (selfHeader(file, index) ?: enclosingFunction(file, index))?.override == true

    private fun selfHeader(file: SourceText, index: Int): FunctionHeader? {
        if (file.language != Language.KOTLIN) return null
        val match = KOTLIN_EXPRESSION_BODY.find(file.code[index]) ?: return null
        return FunctionHeader(match.groupValues[1], OVERRIDE.containsMatchIn(file.code[index]))
    }

    private val OVERRIDE = Regex("""\boverride\b""")

    private fun enclosingFunction(file: SourceText, index: Int): FunctionHeader? {
        var depth = 0
        for (j in index - 1 downTo 0) {
            val code = file.code[j]
            for (k in code.indices.reversed()) {
                when (code[k]) {
                    '}' -> depth++
                    '{' -> if (depth > 0) depth-- else functionHeader(file, j)?.let { return it }
                }
            }
        }
        return null
    }

    private fun functionHeader(file: SourceText, index: Int): FunctionHeader? {
        val code = file.code[index]
        if (file.language == Language.KOTLIN) {
            if (!Regex("""\bfun\b""").containsMatchIn(code)) return null
            val type = KOTLIN_RETURN_TYPE.findAll(code).lastOrNull()?.groupValues?.get(1)
            return FunctionHeader(type, OVERRIDE.containsMatchIn(code))
        }
        val match = JAVA_FUNCTION.find(code) ?: return null
        val type = match.groupValues[1]
        if (type in NOT_A_RETURN_TYPE) return null
        return FunctionHeader(type, javaOverride(file, index))
    }

    private fun javaOverride(file: SourceText, index: Int): Boolean {
        if ("@Override" in file.code[index]) return true
        var j = index - 1
        while (j >= 0 && file.code[j].isBlank()) j--
        while (j >= 0 && file.code[j].trim().startsWith("@")) {
            if (file.code[j].trim().startsWith("@Override")) return true
            j--
        }
        return false
    }

    private fun removeCall(file: SourceText, index: Int): String? {
        val java = file.language == Language.JAVA
        val trimmed = file.code[index].trim()
        if (java && !trimmed.endsWith(";")) return null
        val statement = trimmed.removeSuffix(";")
        if (!statement.endsWith(")") || !CALL_HEAD.containsMatchIn(statement) || !isComplete(statement)) return null
        if (statement.substringBefore('(').substringBefore('.') in NOT_A_CALL) return null
        val previous = file.code.take(index).lastOrNull { it.isNotBlank() }?.trimEnd()?.last()
        val next = file.code.drop(index + 1).firstOrNull { it.isNotBlank() }?.trimStart()?.first()
        if (previous != null && previous in CONTINUATION_ENDS) return null
        if (next != null && next in ")].") return null
        val line = file.lines[index]
        return line.substring(0, line.length - line.trimStart().length) + "; // $MARKER: removed call"
    }

    private fun changeConstant(file: SourceText, index: Int): String? {
        val code = file.code[index]
        val line = file.lines[index]
        val match = (if (file.language == Language.JAVA) JAVA_CONSTANT else KOTLIN_CONSTANT).find(code) ?: return null
        val range = match.groups[1]?.range ?: return null
        val literal = line.substring(range)
        val changed = when {
            literal == "true" -> "false"
            literal == "false" -> "true"
            literal.startsWith("\"") -> literal.dropLast(1) + "#\""
            else -> {
                val parts = INTEGER.matchEntire(literal) ?: return null
                val value = parts.groupValues[1].toLongOrNull() ?: return null
                "${value + 1}${parts.groupValues[2]}"
            }
        }
        return line.substring(0, range.first) + changed + line.substring(range.last + 1)
    }

    private fun changeResource(file: SourceText, index: Int): String? {
        val firstValue = file.lines.indices.firstNotNullOfOrNull { i -> resourceValueEnd(file, i)?.let { i to it } } ?: return null
        if (firstValue.first != index) return null
        val line = file.lines[index]
        return line.substring(0, firstValue.second) + "#" + line.substring(firstValue.second)
    }

    /** Index in the line where a value ends and `#` can be appended, or null when the line holds no mutable value. */
    private fun resourceValueEnd(file: SourceText, index: Int): Int? {
        val line = file.lines[index]
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        return when (file.language) {
            Language.PROPERTIES -> {
                if (trimmed.startsWith("#") || trimmed.startsWith("!") || trimmed.endsWith("\\")) return null
                if ('=' in trimmed || ':' in trimmed) line.trimEnd().length else null
            }
            Language.YAML -> {
                if (trimmed.startsWith("#") || trimmed == "---") return null
                val value = YAML_VALUE.find(line)?.groups?.get(1) ?: return null
                val text = value.value.trimEnd()
                if (text[0] in "|>{[&*#!" || " #" in text) return null
                val end = value.range.first + text.length
                if ((text[0] == '"' || text[0] == '\'') && text.length > 1 && text.last() == text[0]) end - 1 else end
            }
            Language.JSON -> JSON_STRING_VALUE.find(line)?.groups?.get(1)?.range?.last?.plus(1)
            Language.TEXT -> line.trimEnd().length
            else -> null
        }
    }
}
