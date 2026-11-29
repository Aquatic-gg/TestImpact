package gg.aquatic.testimpact.graph

import java.nio.file.Path

/** Total bytes one scan may read from a single root or jar; a root that reads more is a problem, never a partial result. */
internal class ScanBudget(private val limit: Long) {
    private var used = 0L

    val exceeded: Boolean get() = used > limit

    fun charge(bytes: Int) {
        used += bytes
    }

    /** The single problem of an exceeded budget, or nothing while the root fits. */
    fun problem(root: Path): ClassProblem? =
        if (exceeded) ClassProblem(root.toString(), "root exceeds the total read budget of $limit bytes") else null

    companion object {
        const val DEFAULT_MAX_ROOT_BYTES: Long = 512L * 1024 * 1024
    }
}
