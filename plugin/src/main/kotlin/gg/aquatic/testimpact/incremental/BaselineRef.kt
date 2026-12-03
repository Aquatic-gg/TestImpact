package gg.aquatic.testimpact.incremental

/**
 * The baseline a selection was measured against.
 *
 * @property commit the merge base the baseline was recorded at.
 * @property writtenAt when it was recorded.
 */
internal data class BaselineRef(val commit: String, val writtenAt: String)
