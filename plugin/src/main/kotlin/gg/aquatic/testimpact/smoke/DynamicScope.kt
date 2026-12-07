package gg.aquatic.testimpact.smoke

/** The classes a [DynamicHit] may act on. */
internal sealed interface DynamicScope {

    /** Any class of the classpath: the hit loads by a name nothing proves, or cannot be read at all. */
    data object All : DynamicScope

    /**
     * Only classes of [names] and the packages below them: a class that reflects on members or loads by constant
     * names acts on the classes the graph reaches from it and on its own package (Kotlin sealed subclasses), which
     * [names] holds together with the packages its string constants name.
     */
    data class Packages(val names: Set<String>) : DynamicScope {
        fun covers(packageName: String): Boolean =
            names.any { packageName == it || packageName.startsWith("$it.") || it.isEmpty() }
    }
}
