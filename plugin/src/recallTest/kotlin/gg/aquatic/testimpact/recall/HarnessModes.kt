package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode
import java.nio.file.Path

/** Every harness mode and the plugin selection modes still waiting for one. */
internal object HarnessModes {
    val runnable: List<HarnessMode> = listOf(GitDiffMode) + IncrementalScenario.entries.map(::IncrementalMode) + ResultCacheMode

    val planned: List<PlannedMode> = listOf(
        PlannedMode(
            "BASELINE", "TIA-36",
            "changes the baseline snapshot depends on: a file it covers, a file it does not, a stale baseline, a baseline of another base",
        ),
    )

    /** The selection modes none of [modes] measures; the build fails while this is not empty. */
    fun uncovered(modes: List<HarnessMode> = runnable): Set<SelectionMode> =
        SelectionMode.entries.toSet() - modes.map { it.selection }.toSet()

    /** The file the scenarios' prior edit changes: that of the first planned mutant in code, null when there is none. */
    fun priorFile(planned: List<Mutant>): String? = planned.firstOrNull { PriorEdit.supports(it.path) }?.path

    /** The file of the first planned constant mutant in a Kotlin file of [project] that has a constant for [ClockedConstant]; null when none has. */
    fun constantFile(project: Path, planned: List<Mutant>): String? = planned.firstOrNull {
        it.kind == MutantKind.CHANGE_CONSTANT && it.path.endsWith(".kt") && ClockedConstant.insertionLine(project.resolve(it.path)) != null
    }?.path
}
