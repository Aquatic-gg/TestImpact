package gg.aquatic.testimpact.recall

/**
 * What the two builds showed for one mutant. [failing] are the test classes the full run (the oracle) failed in, baseline
 * failures included; [executed] those the selecting run ran; [candidates] all test classes the selection chose from.
 * [reproduced] is false when a second full run did not fail again. [detail] is the selection record kept for escape reports.
 * [fallbackRules] are the rule ids that made the tasks holding a failure run in full; a rule id names a reason, never a project.
 * [fullTasks] holds every task of the selecting build that ran in full (key `module:task`) with its rule id, and
 * [executedByTask] the classes each task ran, so a rule that narrows per task can be asserted per task.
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
    val fallbackRules: List<String> = emptyList(),
    val fallbackNotes: List<String> = emptyList(),
    val wideChange: List<WideChangeCase> = emptyList(),
    val fullTasks: Map<String, String> = emptyMap(),
    val executedByTask: Map<String, Set<String>> = emptyMap(),
)
