package gg.aquatic.testimpact.recall

/**
 * Result of a harness run: the [score], the filter [mismatches] found on the way (selection file and executed classes disagree, or a harness fault such as a `first-run` fallback),
 * whether the time budget stopped it early ([partial]) and how many mutants were [measured] of those [planned].
 */
internal class RecallRun(
    val score: RecallScore,
    val mismatches: List<String>,
    val partial: Boolean,
    val measured: Int,
    val planned: Int,
)
