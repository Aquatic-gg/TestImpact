package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode

/** Every harness mode and the plugin selection modes still waiting for one. */
internal object HarnessModes {
    val runnable: List<HarnessMode> = listOf(GitDiffMode) + IncrementalScenario.entries.map(::IncrementalMode)

    val planned: List<PlannedMode> = listOf(
        PlannedMode(
            "BASELINE", "TIA-36",
            "changes the baseline snapshot depends on: a file it covers, a file it does not, a stale baseline, a baseline of another base",
        ),
        PlannedMode(
            "RESULT_CACHE", "TIA-35",
            "a change inside and outside the cached test inputs, a cache entry of another tree, a hit that must not skip a test",
        ),
    )

    /** The selection modes none of [modes] measures; the build fails while this is not empty. */
    fun uncovered(modes: List<HarnessMode> = runnable): Set<SelectionMode> =
        SelectionMode.entries.toSet() - modes.map { it.selection }.toSet()

    /** The file the scenarios' prior edit changes: that of the first planned mutant in code, null when there is none. */
    fun priorFile(planned: List<Mutant>): String? = planned.firstOrNull { PriorEdit.supports(it.path) }?.path
}
