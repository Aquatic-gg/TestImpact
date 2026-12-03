package gg.aquatic.testimpact.gradle.internal

/**
 * A keyed class the result cache did not reuse.
 *
 * @property reason why it runs.
 * @property runs builds that passed the current key; set only for [MissReason.FEW_RUNS], otherwise 0.
 */
internal data class ClassMiss(val className: String, val reason: MissReason, val runs: Int = 0)
