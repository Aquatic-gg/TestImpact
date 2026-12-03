package gg.aquatic.testimpact.recall

/**
 * Result of a harness run: the [score] of the git-diff selection, the filter [mismatches] found on the way (selection file and
 * executed classes disagree, or a harness fault such as a `first-run` fallback or an unexpected snapshot state, those of other
 * modes prefixed with the mode id), whether the time budget stopped it early ([partial]) and how many mutants were [measured]
 * of those [planned]. [perMode] holds every mode that ran, git-diff included, by id.
 */
internal class RecallRun(
    val score: RecallScore,
    val mismatches: List<String>,
    val partial: Boolean,
    val measured: Int,
    val planned: Int,
    val perMode: Map<String, ModeRun> = emptyMap(),
)
