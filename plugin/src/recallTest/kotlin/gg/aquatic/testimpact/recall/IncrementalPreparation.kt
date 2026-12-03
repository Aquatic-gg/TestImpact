package gg.aquatic.testimpact.recall

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * The state of one [IncrementalScenario] before a selecting build: the prior edit of [tree] tag in [prior], and the snapshot
 * files the scenario promises. Restoring them before every build keeps a snapshot an earlier mutant's green run promoted out.
 */
internal class IncrementalPreparation private constructor(
    private val project: Path,
    private val runs: BuildRuns,
    private val scenario: IncrementalScenario,
    private val prior: String?,
    private val snapshots: Map<String, ByteArray>,
    override val fault: String?,
) : PreparedMode {
    private var original: ByteArray? = null

    override fun touches(mutant: Mutant): Boolean = prior != null && mutant.path == prior

    override fun enter() {
        if (prior != null) {
            val file = project.resolve(prior)
            val bytes = Files.readAllBytes(file)
            original = bytes
            Files.write(file, PriorEdit.apply(bytes, scenario.treeTag))
        }
        runs.restoreSnapshots(snapshots)
    }

    override fun exit() {
        val bytes = original
        if (prior != null && bytes != null) Files.write(project.resolve(prior), bytes)
        original = null
        runs.restoreSnapshots(emptyMap())
    }

    override fun close() {}

    companion object {
        private const val NO_COMMIT = "0000000000000000000000000000000000000000"
        private val BASE_LINES = Regex("(?m)^(base-commit|merge-base)=.*$")

        fun of(scenario: IncrementalScenario, environment: ModeEnvironment): IncrementalPreparation {
            val project = environment.project
            val runs = environment.runs
            val prior = environment.priorFile
                ?: return IncrementalPreparation(
                    project, runs, scenario, null, emptyMap(),
                    "no planned mutant lies in code, so there is no file for the prior edit",
                )
            val tag = scenario.snapshotTag
            val snapshots = when {
                tag == null -> emptyMap()
                scenario == IncrementalScenario.OTHER_WORKTREE -> environment.snapshotsInWorktree(tag)
                scenario == IncrementalScenario.OTHER_BASE -> rebased(environment.snapshotsAt(tag))
                else -> environment.snapshotsAt(tag)
            }
            val fault = if (tag != null && snapshots.isEmpty()) {
                val notes = environment.primeNotes(tag, scenario == IncrementalScenario.OTHER_WORKTREE)
                val said = if (notes.isEmpty()) "" else ": " + notes.joinToString("; ")
                "the priming build for ${scenario.id} left no snapshot$said"
            } else {
                null
            }
            return IncrementalPreparation(project, runs, scenario, prior, snapshots, fault)
        }

        /** [snapshots] with the base commit and merge base of every file replaced by one no repository has. */
        fun rebased(snapshots: Map<String, ByteArray>): Map<String, ByteArray> = snapshots.mapValues { (_, bytes) ->
            val text = String(bytes, StandardCharsets.UTF_8)
            BASE_LINES.replace(text) { "${it.groupValues[1]}=$NO_COMMIT" }.toByteArray(StandardCharsets.UTF_8)
        }
    }
}
