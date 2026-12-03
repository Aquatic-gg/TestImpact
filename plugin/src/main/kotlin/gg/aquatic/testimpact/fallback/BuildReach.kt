package gg.aquatic.testimpact.fallback

/**
 * The questions the narrowing asks of the whole build instead of one task. A changed module script is narrowed to the
 * tasks that read the module only while nothing in the build can carry the change elsewhere: no project script, no
 * convention plugin, no applied script and no settings hook gets hold of another project ([ProjectAccess]), and no
 * build logic holds state shared by every project ([GlobalState]). One that does, wherever it lies, makes every module
 * script reach every task. Pure: the texts are read by the caller.
 */
internal object BuildReach {

    /**
     * @param rootDir repo-relative root directory of the build.
     * @param scripts the build script of every project of the build, null for one outside the repository.
     * @param read the text of a project script, `""` when the project has none, null when it cannot be read.
     */
    fun reachesBeyond(logic: LogicSources, rootDir: String, scripts: List<String?>, read: (String) -> String?): Boolean {
        val shared = logic.texts ?: return true
        val hooked = logic.settings.any { (path, text) ->
            ProjectAccess.hooks(text) || appliesUnknown(logic, rootDir, path.substringBeforeLast('/', ""), text)
        }
        if (hooked) return true
        val sharing = shared.any { (path, text) ->
            ProjectAccess.reaches(text, shared = true) || GlobalState.holds(path, text) || appliesUnknown(logic, rootDir, null, text)
        }
        if (sharing) return true
        return scripts.any { script ->
            if (script == null) return@any true
            val text = read(script) ?: return@any true
            ProjectAccess.reaches(text, shared = false) || appliesUnknown(logic, rootDir, script.substringBeforeLast('/', ""), text)
        }
    }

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
