package gg.aquatic.testimpact.fallback

import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind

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
     * How many modules the changed sources and resources lie in: the path before the last `/src/<set>/`, or the directory of a file
     * outside a `src` tree, which counts every such directory on its own and so errs toward wide.
     */
    fun modules(files: List<ChangedFile>): Int =
        files.flatMap { file -> listOfNotNull(file.before, file.after) }
            .filter { it.kind == FileKind.SOURCE || it.kind == FileKind.RESOURCE }
            .mapTo(HashSet()) { moduleOf(it.path) }
            .size

    private fun moduleOf(path: String): String {
        val normal = "/" + path.replace('\\', '/').trimStart('/')
        var at = normal.lastIndexOf("/src/")
        while (at >= 0 && '/' !in normal.substring(at + SRC.length)) at = normal.lastIndexOf("/src/", at - 1)
        return if (at >= 0) normal.substring(0, at) else normal.substringBeforeLast('/')
    }

    private const val SRC = "/src/"

    private const val MIN_MODULES = 2
}
