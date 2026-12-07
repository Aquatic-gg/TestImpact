package gg.aquatic.testimpact.change

/**
 * The documentation and data files in a source tree that a build does not turn into classes, and the API dumps of the
 * binary-compatibility validator: a test can read one only by naming it in a string, so a change to one is judged by
 * the strings of the task and not by its kind alone.
 */
internal object DataFiles {
    private val DOCUMENTS = setOf("md", "adoc", "rst", "txt")

    /** Structured data that a code generator may read in a production set, where nothing in the classes names it. */
    private val STRUCTURED = setOf("json", "csv")

    /**
     * True for a file inside `src/<set>/`, outside every configured source folder of the projects, whose full-run rule
     * is narrowed: a document in any set, json or csv only in a
     * known test set (`test`, `jmh`, `integrationTest`, `functionalTest` or a name ending in `Test`). The set is the
     * segment after the last `src/<set>/`, so a module nested under `src` is read as its own; a file below a main set
     * (`main`, or a `*Main` such as `commonMain`) stays in it even when a folder named `src` follows. Every other set
     * (Android variants such as `debug`, custom names) is production and keeps the full run. An API dump (see the path overload) lies outside `src` and is narrowed there
     * unless a configured source folder holds it, since the ABI check reads it by convention and no string names it.
     */
    fun isNarrowed(side: FileSnapshot): Boolean = !side.inSourceRoot && isNarrowed(side.path)

    /**
     * The path-only judgement for a file no configured source folder holds (see [FileSnapshot.inSourceRoot]): a file
     * below a code folder after any `src` of the path is never narrowed. An API dump is a file `<name>.api` (also
     * `.klib.api`) directly in a folder `api` or one level below it (`api/<target>/x.api`), with no `src` in the path.
     */
    fun isNarrowed(path: String): Boolean {
        val normal = path.replace('\\', '/')
        if (isAbiDump(normal)) return true
        if (!inSourceTree(normal) || inCodeRoot(normal)) return false
        val extension = normal.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (extension in DOCUMENTS) return true
        if (extension !in STRUCTURED) return false
        val sets = sets(normal)
        return sets.none(::isMain) && sets.lastOrNull()?.let(::isTest) == true
    }

    private fun isAbiDump(path: String): Boolean {
        val segments = path.split('/')
        if (segments.size < 2 || segments.any { it.equals(SRC, ignoreCase = true) } || !segments.last().lowercase().endsWith(ABI_SUFFIX)) return false
        val folders = segments.dropLast(1).takeLast(2)
        return folders.any { it.lowercase() == ABI_FOLDER }
    }

    /**
     * True for a file below `src/<set>/java`, `kotlin`, `groovy` or `scala` of any `src` in the path, not only the last
     * one, since a package may be named `src`: a library such as ApprovalTests builds the path of a file stored beside
     * the test code at run time, so no string names it.
     */
    private fun inCodeRoot(path: String): Boolean {
        val segments = path.split('/')
        return segments.indices.any { segments[it] == SRC && segments.size - it >= 4 && segments[it + 2] in CODE_ROOTS }
    }

    /** The segment after each `src` that has a set and something inside it, outermost first. */
    private fun sets(path: String): List<String> {
        val segments = path.split('/')
        return segments.indices.filter { segments[it] == SRC && segments.size - it >= 3 }.map { segments[it + 1] }
    }

    private fun isMain(set: String): Boolean = set == MAIN || set.endsWith(MAIN_SUFFIX)

    private fun isTest(set: String): Boolean = set in TEST_SETS || set.endsWith(TEST_SUFFIX)

    private val TEST_SETS = setOf("test", "jmh", "integrationTest", "functionalTest")
    private const val TEST_SUFFIX = "Test"
    private val CODE_ROOTS = setOf("java", "kotlin", "groovy", "scala")
    private const val SRC = "src"
    private const val ABI_SUFFIX = ".api"
    private const val ABI_FOLDER = "api"
    private const val MAIN = "main"
    private const val MAIN_SUFFIX = "Main"

    /** True for a path `.../src/<set>/<something>`. */
    fun inSourceTree(path: String): Boolean {
        val segments = path.split('/')
        val src = segments.indexOf("src")
        return src >= 0 && segments.size - src >= 3
    }
}
