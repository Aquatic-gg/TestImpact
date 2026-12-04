package gg.aquatic.testimpact.fallback

/**
 * The questions the data-file narrowing asks of the build logic instead of one script: whether a script applies one
 * whose text was not read, and whether a convention plugin or script plugin names a data file. Pure: the texts are
 * read by the caller.
 */
internal object BuildReach {

    /**
     * Whether [text] applies a script whose text is not among the build logic that was read: one outside the read
     * directories, one that is no script by its name, or one that cannot be placed.
     *
     * @param scriptDir repo-relative directory of the project [text] runs for, null when it may run for any.
     */
    fun appliesUnknown(logic: LogicSources, rootDir: String, scriptDir: String?, text: String): Boolean =
        AppliedScripts.of(text).any { target ->
            val path = target?.let { AppliedScripts.resolve(it, scriptDir, rootDir) }
            path == null || !logic.covers(path)
        }

    /**
     * Whether a string literal of the build logic names the data file [path]: a convention plugin that feeds a
     * directory to a code generator does so for every project that applies it, so each directory above the source
     * tree of the file stands in for the project. A directory inside the tree holds no project, and a path relative
     * to one would lose the `src/<set>` that keeps a set name (`"main"`) from naming every file below it.
     */
    fun namedByLogic(logic: LogicSources, path: String): Boolean {
        val shared = logic.texts ?: return true
        val directories = path.split('/').dropLast(1)
        val tree = directories.indices.lastOrNull { directories[it].equals(SRC, ignoreCase = true) && it + 1 < directories.size }
        val holders = directories.take(tree ?: directories.size)
        val above = holders.indices.map { holders.take(it + 1).joinToString("/") }
        return shared.values.any { ScriptNaming.names(path, above, it) }
    }

    private const val SRC = "src"
}
