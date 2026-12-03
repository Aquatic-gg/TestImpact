package gg.aquatic.testimpact.escalation.state

/** The class names the state files accept, and the outer class a nested one is recorded under. */
internal object ClassNames {
    internal const val MAX_LENGTH = 1_024

    /**
     * Any JVM class name is stored, such as a Kotlin class named with backticks (spaces, parentheses); nested and
     * generated classes arrive under their outer class. Refused are the
     * characters a class name cannot hold (`;` `[` `/`), `*` (the test filter would read it as a wildcard and the next
     * run could not narrow exactly), and line breaks, control, format and unpaired surrogate characters. The line format
     * needs no escaping: a line is split at its first `=` and ends at a line break, so refusing those is the protection.
     */
    fun isValid(name: String): Boolean {
        if (name.isEmpty() || name.length > MAX_LENGTH) return false
        return name.codePoints().allMatch { isAllowed(it) }
    }

    /** The outer class of a nested class name (`app.A$B` is `app.A`); a name without a nested part is returned as is. */
    fun outer(name: String): String {
        val simpleStart = name.lastIndexOf('.') + 1
        val dollar = name.indexOf('$', simpleStart + 1)
        return if (dollar > 0) name.substring(0, dollar) else name
    }

    private fun isAllowed(codePoint: Int): Boolean = when {
        codePoint == ';'.code || codePoint == '['.code || codePoint == '/'.code || codePoint == '*'.code -> false
        codePoint in Character.MIN_SURROGATE.code..Character.MAX_SURROGATE.code -> false
        codePoint == 0x2028 || codePoint == 0x2029 -> false
        Character.isISOControl(codePoint) -> false
        Character.getType(codePoint) == Character.FORMAT.toInt() -> false
        else -> true
    }
}
