package gg.aquatic.testimpact.fallback

import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Decides, for one Test task, what a changed precompiled script plugin means. The appliers come from the Gradle model;
 * text only ever adds full runs elsewhere, see [LogicEscape].
 */
internal object LogicReach {

    /**
     * @param ids the plugin ids the changed script can have, see [LogicPlugins.idsOf].
     * @param snapshot project path to its build directory and the entries (`class<TAB>location`) of the plugins it
     * applied; null when the model cannot be trusted.
     * @param descriptors implementation class to the ids that name it, see `PluginDescriptors`.
     * @param ownProjectPath the path of the task's project.
     * @param pathEntries the class roots and archives of the task's test runtime path.
     * @param inputPaths the absolute paths the declared input files and the system property values of the Test task name,
     * see [InputNaming.resolvedPaths]; a path that is not absolute is unresolved.
     * @param top the repository the paths are judged against.
     * @param gradleUserHome the Gradle user home, normalised and absolute; null when not known. A home inside the
     * repository holds only external artifacts, so its entries count as external, see [inUserHome].
     */
    fun decide(
        ids: Set<String>,
        snapshot: Map<String, Pair<String, List<String>>>?,
        descriptors: Map<String, Set<String>>,
        ownProjectPath: String,
        pathEntries: Collection<String>,
        inputPaths: Collection<String>,
        top: Path,
        gradleUserHome: Path? = null,
    ): LogicVerdict {
        if (snapshot.isNullOrEmpty()) return LogicVerdict.Unresolved("the plugins applied by the projects are not known")
        if (ownProjectPath !in snapshot) return LogicVerdict.Unresolved("the plugins applied by $ownProjectPath were not recorded")
        val missing = ids.filter { id -> descriptors.values.none { id in it } }.sorted()
        if (missing.isNotEmpty()) return LogicVerdict.Unresolved("plugin id ${missing.first()} is not in the plugin descriptors")
        val classes = descriptors.filterValues { named -> ids.any { it in named } }.keys
        val appliers = snapshot.filterValues { (_, entries) -> entries.any { it.substringBefore('\t') in classes } }.keys
        if (appliers.isEmpty()) {
            return LogicVerdict.Unresolved("no project records the implementation class of the plugin (${classes.sorted().joinToString().take(SHOWN)})")
        }
        if (ownProjectPath in appliers) return LogicVerdict.Applied
        val directories = ArrayList<Pair<Path, String>>(snapshot.size)
        for ((path, value) in snapshot) {
            val directory = absolute(value.first) ?: return LogicVerdict.Unresolved("the build directory of $path is not a path")
            directories += directory to path
        }
        val owner = { entry: Path ->
            directories.filter { entry.startsWith(it.first) }.maxByOrNull { it.first.nameCount }?.second
        }
        var consumes = false
        for (entry in pathEntries) {
            val path = absolute(entry) ?: return LogicVerdict.Unresolved("the class path entry '${entry.take(SHOWN)}' is not an absolute path")
            val project = owner(path)
            if (project == null && path.startsWith(top) && !inUserHome(path, top, gradleUserHome)) {
                return LogicVerdict.Unresolved("the class path entry '${entry.take(SHOWN)}' lies in the repository under no build directory")
            }
            if (project != null && transformed(path)) {
                return LogicVerdict.Unresolved("the class path entry '${entry.take(SHOWN)}' is a transformed artifact of unknown origin")
            }
            if (project in appliers) consumes = true
        }
        for (entry in inputPaths) {
            val path = absolute(entry) ?: return LogicVerdict.Unresolved("the input '${entry.take(SHOWN)}' is not an absolute path")
            val project = owner(path)
            if (project != null && transformed(path)) {
                return LogicVerdict.Unresolved("the input '${entry.take(SHOWN)}' is a transformed artifact of unknown origin")
            }
            if (project in appliers) consumes = true
        }
        return if (consumes) LogicVerdict.Applied else LogicVerdict.NotApplied
    }

    /**
     * True when [path] lies in a Gradle user home that is strictly inside [top]. A home equal to [top], or one that
     * contains it, exempts nothing: the repository's own outputs would be taken for external artifacts.
     */
    internal fun inUserHome(path: Path, top: Path, home: Path?): Boolean =
        home != null && home != top && home.startsWith(top) && path.startsWith(home)

    /** Gradle keeps the output of an artifact transform inside the build directory of the project that asked for it. */
    private fun transformed(path: Path): Boolean = path.any { it.toString() == TRANSFORMS }

    private fun absolute(text: String): Path? = try {
        Path.of(text).takeIf { it.isAbsolute }?.normalize()
    } catch (_: InvalidPathException) {
        null
    }

    private const val SHOWN = 120
    private const val TRANSFORMS = ".transforms"
}
