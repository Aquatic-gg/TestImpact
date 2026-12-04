package gg.aquatic.testimpact.incremental

import java.nio.file.Path

internal sealed interface BaselineRunResult {
    /**
     * @property files every baseline of [commit] in the store after the run
     * @property written how many of [files] the run created or changed
     */
    data class Published(
        val commit: String,
        val ref: String,
        val files: List<Path>,
        val written: Int,
    ) : BaselineRunResult {
        val unchanged: Int get() = files.size - written
    }

    data class Failed(val reason: String) : BaselineRunResult
}
