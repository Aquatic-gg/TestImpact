package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot

/** The wide-change threshold: a change that reaches most of the test classes is cheaper to run in full. */
internal object WideChange {

    /**
     * @param selected test classes the change reaches
     * @param candidates test classes the task has
     * @param percent the share of [candidates] that [selected] must exceed
     * @param minClasses fewer candidates than this never count as wide
     * @param changedModules modules that hold a changed source or resource, see [modules]; a change in one module is
     * the widely used constant of that module, which a selection handles, so fewer than two never count as wide.
     */
    fun exceeds(selected: Int, candidates: Int, percent: Int, minClasses: Int, changedModules: Int = Int.MAX_VALUE): Boolean =
        changedModules >= MIN_MODULES && candidates >= minClasses && selected.toLong() * 100 > percent.toLong() * candidates

    /**
     * How many modules the changed sources and resources lie in: the path before the last `/src/<set>/` of the source
     * or resource root, or the directory of a file outside a `src` tree, which counts every such directory on its own
     * and so errs toward wide. The root is the directory without the package of the declared classes, or without the
     * resource path, so a package named `src` is not read as a nested module.
     */
    fun modules(files: List<ChangedFile>): Int =
        files.flatMap { file -> listOfNotNull(file.before, file.after) }
            .filter { it.kind == FileKind.SOURCE || it.kind == FileKind.RESOURCE }
            .mapTo(HashSet()) { moduleOf(it) }
            .size

    private fun moduleOf(file: FileSnapshot): String {
        val normal = "/" + file.path.replace('\\', '/').trimStart('/')
        val root = rootOf(normal, file) + "/"
        var at = root.lastIndexOf(SRC)
        while (at >= 0 && '/' !in root.substring(at + SRC.length)) at = root.lastIndexOf(SRC, at - 1)
        return if (at >= 0) root.substring(0, at) else normal.substringBeforeLast('/')
    }

    /** The source or resource root of [file] at [normal], or its directory when neither its package nor its resource path tells. */
    private fun rootOf(normal: String, file: FileSnapshot): String {
        val directory = normal.substringBeforeLast('/')
        val resource = file.resourcePath?.replace('\\', '/')?.trimStart('/')
        if (!resource.isNullOrEmpty() && normal.endsWith("/$resource")) return normal.removeSuffix("/$resource")
        val packageDirectory = file.classes.firstOrNull()?.substringBeforeLast('.', "")?.replace('.', '/')
        if (!packageDirectory.isNullOrEmpty() && directory.endsWith("/$packageDirectory")) return directory.removeSuffix("/$packageDirectory")
        return directory
    }

    private const val SRC = "/src/"

    private const val MIN_MODULES = 2
}
