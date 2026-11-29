package gg.aquatic.testimpact.recall

/**
 * What the two builds showed for one mutant. [failing] are the test classes the full run (the oracle) failed in, baseline
 * failures included; [executed] those the selecting run ran; [candidates] all test classes the selection chose from.
 * [reproduced] is false when a second full run did not fail again. [detail] is the selection record kept for escape reports.
 */
internal data class MutantObservation(
    val mutant: Mutant,
    val compiled: Boolean,
    val failing: Set<String> = emptySet(),
    val unattributed: Boolean = false,
    val executed: Set<String> = emptySet(),
    val candidates: Int = 0,
    val fullFallback: Boolean = false,
    val reproduced: Boolean = true,
    val detail: String = "",
)
