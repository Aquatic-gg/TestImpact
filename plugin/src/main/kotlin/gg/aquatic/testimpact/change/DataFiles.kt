package gg.aquatic.testimpact.change

/**
 * The documentation and data files in a source tree that a build does not turn into classes: a test can read one only
 * by naming it in a string, so a change to one is judged by the strings of the task and not by its kind alone.
 */
internal object DataFiles {
    private val EXTENSIONS = setOf("md", "adoc", "rst", "txt", "json", "csv")

    /** True for a file of a listed extension inside `src/<set>/`, the files whose full-run rule is narrowed. */
    fun isNarrowed(path: String): Boolean {
        val normal = path.replace('\\', '/')
        return normal.substringAfterLast('/').substringAfterLast('.', "").lowercase() in EXTENSIONS && inSourceTree(normal)
    }

    /** True for a path `.../src/<set>/<something>`. */
    fun inSourceTree(path: String): Boolean {
        val segments = path.split('/')
        val src = segments.indexOf("src")
        return src >= 0 && segments.size - src >= 3
    }
}
