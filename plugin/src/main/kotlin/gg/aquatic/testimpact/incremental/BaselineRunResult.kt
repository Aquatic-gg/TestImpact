package gg.aquatic.testimpact.incremental

import java.nio.file.Path

internal sealed interface BaselineRunResult {
    /** @property fresh false when the baselines of [commit] were all there before the run and the run changed none. */
    data class Published(
        val commit: String,
        val ref: String,
        val files: List<Path>,
        val fresh: Boolean,
    ) : BaselineRunResult

    data class Failed(val reason: String) : BaselineRunResult
}
