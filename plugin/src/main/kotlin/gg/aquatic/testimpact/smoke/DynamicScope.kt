package gg.aquatic.testimpact.smoke

/** The classes a [DynamicHit] may act on. */
internal sealed interface DynamicScope {

    /** The scope as the detail of a decision prints it: `all`, or `packages` and the sorted package names. */
    fun describe(): String

    /** Any class of the classpath: the hit loads by a name nothing proves, or cannot be read at all. */
    data object All : DynamicScope {
        override fun describe(): String = "all"
    }

    /**
     * Only classes of [names] and the packages below them: a class that reflects on members or loads by constant
     * names acts on the classes the graph reaches from it and on its own package (Kotlin sealed subclasses), which
     * [names] holds together with the packages its string constants name.
     */
    data class Packages(val names: Set<String>) : DynamicScope {
        fun covers(packageName: String): Boolean =
            names.any { packageName == it || packageName.startsWith("$it.") || it.isEmpty() }

        override fun describe(): String {
            val sorted = names.map { it.ifEmpty { DEFAULT_PACKAGE } }.sorted()
            val shown = sorted.take(MAX_SHOWN).joinToString(", ")
            return if (sorted.size > MAX_SHOWN) "packages $shown and ${sorted.size - MAX_SHOWN} more" else "packages $shown"
        }

        private companion object {
            const val MAX_SHOWN = 5
            const val DEFAULT_PACKAGE = "(default package)"
        }
    }
}
