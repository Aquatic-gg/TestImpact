package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.escalation.state.RedState

/**
 * The red memory of a Test task as the report shows it. [MemoryState.NONE] and [MemoryState.DAMAGED] are never a
 * verdict: only [verdict] says the last full run was green with nothing owed.
 *
 * @property red red class names, sorted; empty unless [state] is known.
 * @property quickNotRun red classes that had no result because the last quick run stopped at its first failure; null
 *   unless it stopped.
 */
internal data class RedMemory(
    val state: MemoryState,
    val fullRunRequired: Boolean,
    val unknownFailure: Boolean,
    val lastPhase: String?,
    val lastResult: String?,
    val verdict: Boolean,
    val red: List<String>,
    val quickNotRun: Int? = null,
) {

    enum class MemoryState { NONE, KNOWN, DAMAGED }

    companion object {

        val NONE = RedMemory(MemoryState.NONE, false, false, null, null, false, emptyList())

        private val DAMAGED = RedMemory(MemoryState.DAMAGED, true, true, null, null, false, emptyList())

        fun of(state: RedState): RedMemory = when {
            state.isCorrupt() -> DAMAGED
            state == RedState.NONE -> NONE
            else -> RedMemory(
                state = MemoryState.KNOWN,
                fullRunRequired = state.fullRunRequired,
                unknownFailure = state.unknownFailure,
                lastPhase = state.lastPhase?.text,
                lastResult = state.lastResult?.text,
                verdict = state.isVerdict(),
                red = state.red.sorted(),
                quickNotRun = state.quickNotRun,
            )
        }
    }
}
