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
     * a main set. The set is the segment after the last `src/<set>/`, so a module nested under `src` is read as its own;
     * `main` and a `*Main` set (Kotlin Multiplatform `commonMain`, `jvmMain`) are main sets, and so is the file when any
     * `src/<set>/` above it names one, which keeps a folder named `src` inside a main set main.
     */
    fun isNarrowed(path: String): Boolean {
        val normal = path.replace('\\', '/')
        if (!inSourceTree(normal)) return false
        val extension = normal.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (extension in DOCUMENTS) return true
        return extension in STRUCTURED && sets(normal).none(::isMain)
    }

    /** The segment after each `src` that has a set and something inside it, outermost first. */
    private fun sets(path: String): List<String> {
        val segments = path.split('/')
        return segments.indices.filter { segments[it] == SRC && segments.size - it >= 3 }.map { segments[it + 1] }
    }

    private fun isMain(set: String): Boolean = set == MAIN || set.endsWith(MAIN_SUFFIX)

    private const val SRC = "src"
    private const val MAIN = "main"
    private const val MAIN_SUFFIX = "Main"

    /** True for a path `.../src/<set>/<something>`. */
    fun inSourceTree(path: String): Boolean {
        val segments = path.split('/')
        val src = segments.indexOf("src")
        return src >= 0 && segments.size - src >= 3
    }
}
