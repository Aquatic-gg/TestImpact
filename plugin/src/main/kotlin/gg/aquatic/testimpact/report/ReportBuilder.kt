package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.gradle.CachedEntry
import gg.aquatic.testimpact.gradle.TaskOutcome
import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome
import gg.aquatic.testimpact.gradle.internal.ResultCacheOutcome
import gg.aquatic.testimpact.seed.internal.NondeterministicApis
import gg.aquatic.testimpact.gradle.internal.SelectionOutcome
import gg.aquatic.testimpact.select.SelectedTest
import gg.aquatic.testimpact.select.Selection

/**
 * Turns the outcomes of the Test tasks' selection runs into the report model; free text is scrubbed of absolute paths.
 * A task's result is the decision of its run, the same one its selection task writes.
 */
internal object ReportBuilder {

    const val NOT_ANALYSED = "NOT_ANALYSED"

    /**
     * The changes are the ones of the first task (by path) that read them: every task of a project sees the same files,
     * only whether a file maps to classes can differ, and that shows in the task's rule. [ImpactReport.forced] is set
     * only when every task that read the changes is decided by the same change rule.
     */
    fun build(
        project: String,
        outcomes: List<SelectionOutcome>,
        scrubber: PathScrubber,
        memory: Map<String, RedState> = emptyMap(),
    ): ImpactReport {
        val sorted = outcomes.sortedBy { it.decision.taskPath }
        val tasks = sorted.map { outcome ->
            val shown = memory[outcome.decision.taskPath]?.let(RedMemory::of) ?: RedMemory.NONE
            task(outcome, scrubber).copy(redMemory = shown)
        }
        val known = tasks.filter { it.result == ImpactReport.Result.SELECTED }
        val first = sorted.firstOrNull { it.detection != null }
        val forced = first?.changeRule?.takeIf { shown ->
            sorted.all { outcome -> outcome.detection == null || outcome.changeRule == shown }
        }
        val detectionMs = sorted.sumOf { it.detectionMillis }
        val selection = tasks.sumOf { it.durationMs }
        return ImpactReport(
            project = project,
            changes = changes(first?.detection, outcomes.isEmpty(), scrubber),
            forced = forced?.let { ReportRules.decisionRule(it.id, scrubber.scrub(first?.decision?.fullDetail.orEmpty())) },
            tasks = tasks,
            totals = ImpactReport.Totals(
                tasks = tasks.size,
                fullRunTasks = tasks.size - known.size,
                selectedTests = known.sumOf { it.tests.size },
                candidates = known.sumOf { it.counts?.candidates ?: 0 },
            ),
            durations = ImpactReport.Durations(detectionMs, selection, detectionMs + selection),
        )
    }

    private fun changes(
        detection: ChangeDetection?,
        noTasks: Boolean,
        scrubber: PathScrubber,
    ): ImpactReport.Changes = when (detection) {
        null -> ImpactReport.Changes(
            state = ImpactReport.State.UNKNOWN,
            baseRef = null,
            baseCommit = null,
            mergeBase = null,
            reason = NOT_ANALYSED,
            detail = if (noTasks) "the project has no Test task" else "every task was decided before reading the changes",
            files = emptyList(),
        )

        is ChangeDetection.Known -> ImpactReport.Changes(
            state = ImpactReport.State.KNOWN,
            baseRef = detection.baseRef,
            baseCommit = detection.baseCommit,
            mergeBase = detection.mergeBase,
            reason = null,
            detail = null,
            files = detection.files.map(::file),
        )

        is ChangeDetection.Unknown -> ImpactReport.Changes(
            state = ImpactReport.State.UNKNOWN,
            baseRef = null,
            baseCommit = null,
            mergeBase = null,
            reason = detection.reason.name,
            detail = scrubber.scrub(detection.detail),
            files = emptyList(),
        )
    }

    private fun file(changed: ChangedFile) = ImpactReport.File(
        path = changed.path,
        status = changed.status.name,
        kind = (changed.after ?: changed.before)?.kind?.name.orEmpty(),
        classes = changed.reachedClasses,
    )

    private fun task(outcome: SelectionOutcome, scrubber: PathScrubber): ImpactReport.Task {
        val decision = outcome.decision
        val selection = outcome.selection
        val durationMs = (decision.analysisMillis - outcome.detectionMillis).coerceAtLeast(0)
        val unreadable = (selection as? Selection.Known)?.unreadable.orEmpty().map {
            ImpactReport.Unreadable(it.name, scrubber.scrub(it.location), scrubber.scrub(it.message))
        }
        val incremental = outcome.incremental?.let { incremental(it, scrubber) }
        val resultCache = outcome.resultCache?.let { resultCache(it, decision.cached, scrubber) }
        if (decision.outcome != TaskOutcome.FULL && selection is Selection.Known) {
            return ImpactReport.Task(
                path = decision.taskPath,
                result = ImpactReport.Result.SELECTED,
                rule = null,
                counts = ImpactReport.Counts(selection.tests.size, selection.recognisedCount, selection.candidateCount),
                tests = selection.tests.map { test(it, scrubber) },
                durationMs = durationMs,
                unreadable = unreadable,
                incremental = incremental,
                resultCache = resultCache,
            )
        }
        if (decision.outcome == TaskOutcome.EMPTY) {
            // A full run whose every class the result cache left out: nothing runs, and no rule forces anything.
            return ImpactReport.Task(
                path = decision.taskPath,
                result = ImpactReport.Result.SELECTED,
                rule = null,
                counts = ImpactReport.Counts(0, 0, 0),
                tests = emptyList(),
                durationMs = durationMs,
                unreadable = unreadable,
                incremental = incremental,
                resultCache = resultCache,
            )
        }
        val rule = ReportRules.decisionRule(decision.fullRule.orEmpty(), scrubber.scrub(decision.fullDetail.orEmpty()))
        return ImpactReport.Task(
            path = decision.taskPath,
            result = ImpactReport.Result.FULL,
            rule = rule,
            counts = null,
            tests = emptyList(),
            durationMs = durationMs,
            unreadable = unreadable,
            incremental = incremental,
            resultCache = resultCache,
        )
    }

    private fun resultCache(outcome: ResultCacheOutcome, cached: List<CachedEntry>, scrubber: PathScrubber) =
        ImpactReport.ResultCache(
            state = when {
                outcome.refusal != null -> "refused"
                outcome.reused > 0 -> "reused"
                else -> "none"
            },
            refusal = outcome.refusal?.let(scrubber::scrub),
            reused = cached.map { ImpactReport.Reused(it.className, it.runId, it.at.toString(), it.runs) },
            notCacheable = outcome.notCacheable.entries.sortedBy { it.key.name }.associate { it.key.name.lowercase() to it.value },
            blocked = outcome.blocked,
            misses = outcome.misses,
            tainting = outcome.tainting.map { found ->
                ImpactReport.Tainting(
                    className = found.taint.source,
                    reason = found.taint.reason.name.lowercase(),
                    groups = found.taint.calls.map { NondeterministicApis.names(it.group).first() },
                    apis = found.taint.calls.map { it.api },
                    classes = found.classes,
                )
            },
        )

    private fun incremental(outcome: IncrementalOutcome, scrubber: PathScrubber) = ImpactReport.Incremental(
        state = outcome.state.name.lowercase(),
        reason = outcome.reason,
        snapshotId = outcome.snapshotId,
        writtenAt = outcome.writtenAt,
        changedSinceSnapshot = outcome.delta.map(scrubber::scrub),
        gitDiffSelected = outcome.gitDiffSelected,
    )

    private fun test(selected: SelectedTest, scrubber: PathScrubber): ImpactReport.Test {
        val path = selected.path
        return ImpactReport.Test(
            className = selected.className,
            reason = selected.reason.name,
            recognised = selected.recognised,
            changedFile = scrubber.scrub(path.origin),
            seedClass = path.start,
            reachedClass = path.edges.lastOrNull()?.from ?: path.start,
            path = path.edges.mapIndexed { index, edge ->
                ImpactReport.Step(edge.from, edge.to, edge.kind.name, path.seedKinds[index]?.name)
            },
        )
    }
}
