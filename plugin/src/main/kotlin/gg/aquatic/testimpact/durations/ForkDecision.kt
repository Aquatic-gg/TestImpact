package gg.aquatic.testimpact.durations

/** The fork count a Test task should run with and the rule that chose it. */
internal data class ForkDecision(val forks: Int, val reason: ForkReason)
