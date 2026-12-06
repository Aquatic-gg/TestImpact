package gg.aquatic.testimpact.smoke

import gg.aquatic.testimpact.select.ReachPath

/**
 * Whether the smoke run can be skipped for a change. [skip] is true only for [SmokeReason.UNREACHED]; anything the
 * analysis cannot prove is a run.
 *
 * @property detail what to tell the user, naming the first cause.
 * @property reached the paths from a changed class to a smoke root, at most [MAX_REACHED], sorted by root.
 */
internal data class SmokeDecision(
    val reason: SmokeReason,
    val detail: String,
    val reached: List<ReachPath> = emptyList(),
) {
    val skip: Boolean get() = reason == SmokeReason.UNREACHED

    companion object {
        const val MAX_REACHED = 20

        fun run(reason: SmokeReason, detail: String): SmokeDecision {
            require(reason != SmokeReason.UNREACHED) { "an unreached change is a skip" }
            return SmokeDecision(reason, detail)
        }
    }
}
