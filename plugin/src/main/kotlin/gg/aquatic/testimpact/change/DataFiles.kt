package gg.aquatic.testimpact.change

/**
 * The documentation and data files in a source tree that a build does not turn into classes: a test can read one only
 * by naming it in a string, so a change to one is judged by the strings of the task and not by its kind alone.
 */
internal object DataFiles {
    private val DOCUMENTS = setOf("md", "adoc", "rst", "txt")

    /** Structured data that a code generator may read in the main source set, where nothing in the classes names it. */
    private val STRUCTURED = setOf("json", "csv")

    /**
     * True for a file inside `src/<set>/` whose full-run rule is narrowed: a document in any set, json or csv outside
     * the main set.
     */
    fun isNarrowed(path: String): Boolean {
        val normal = path.replace('\\', '/')
        if (!inSourceTree(normal)) return false
        val extension = normal.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (extension in DOCUMENTS) return true
        val segments = normal.split('/')
        return extension in STRUCTURED && segments[segments.indexOf("src") + 1] != "main"
    }

    /** True for a path `.../src/<set>/<something>`. */
    fun inSourceTree(path: String): Boolean {
        val segments = path.split('/')
        val src = segments.indexOf("src")
        return src >= 0 && segments.size - src >= 3
    }
}
