package gg.aquatic.testimpact.escalation

/**
 * How the quick phase of one Test task ended in this build: the red outer classes, and a failure without a class.
 * [notRun] is set when the phase stopped at its first failure: the red classes that had no result.
 */
internal data class QuickOutcome(val failures: Set<String>, val unknown: Boolean, val notRun: Int? = null) {
    val red: Boolean get() = failures.isNotEmpty() || unknown
}
