package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.report.internal.JsonWriter

/**
 * `report.json`, schema [REPORT_SCHEMA_VERSION]. Every key is always present (null when it does not apply) and in a
 * fixed order; only the `durationsMs` objects differ between two runs on the same tree.
 */
internal object ReportJson {

    fun render(report: ImpactReport): String = JsonWriter.write(
        linkedMapOf(
            "schemaVersion" to REPORT_SCHEMA_VERSION,
            "project" to report.project,
            "changes" to changes(report.changes),
            "forced" to report.forced?.let(::rule),
            "tasks" to report.tasks.map(::task),
            "totals" to linkedMapOf(
                "tasks" to report.totals.tasks,
                "fullRunTasks" to report.totals.fullRunTasks,
                "selectedTests" to report.totals.selectedTests,
                "candidates" to report.totals.candidates,
            ),
            "durationsMs" to linkedMapOf(
                "detection" to report.durations.detectionMs,
                "selection" to report.durations.selectionMs,
                "total" to report.durations.totalMs,
            ),
        ),
    )

    private fun changes(changes: ImpactReport.Changes) = linkedMapOf(
        "state" to changes.state.name.lowercase(),
        "baseRef" to changes.baseRef,
        "baseCommit" to changes.baseCommit,
        "mergeBase" to changes.mergeBase,
        "reason" to changes.reason,
        "detail" to changes.detail,
        "files" to changes.files.map {
            linkedMapOf(
                "path" to it.path,
                "status" to it.status,
                "kind" to it.kind,
                "classes" to it.classes,
            )
        },
    )

    private fun rule(rule: ImpactReport.Rule) = linkedMapOf(
        "reason" to rule.reason,
        "text" to rule.text,
        "detail" to rule.detail,
    )

    private fun task(task: ImpactReport.Task) = linkedMapOf(
        "path" to task.path,
        "result" to task.result.name.lowercase(),
        "rule" to task.rule?.let(::rule),
        "counts" to task.counts?.let {
            linkedMapOf("selected" to it.selected, "recognised" to it.recognised, "candidates" to it.candidates)
        },
        "tests" to task.tests.map(::test),
        "unreadable" to task.unreadable.map {
            linkedMapOf("className" to it.className, "location" to it.location, "problem" to it.problem)
        },
        "durationsMs" to linkedMapOf("selection" to task.durationMs),
        "redMemory" to linkedMapOf(
            "state" to task.redMemory.state.name.lowercase(),
            "fullRunRequired" to task.redMemory.fullRunRequired,
            "unknownFailure" to task.redMemory.unknownFailure,
            "lastPhase" to task.redMemory.lastPhase,
            "lastResult" to task.redMemory.lastResult,
            "verdict" to task.redMemory.verdict,
            "red" to task.redMemory.red,
            "quickNotRun" to task.redMemory.quickNotRun,
        ),
        "incremental" to task.incremental?.let(::incremental),
        "resultCache" to task.resultCache?.let(::resultCache),
        "durations" to linkedMapOf(
            "state" to task.durations.state.name.lowercase(),
            "ordering" to task.durations.ordering,
            "order" to task.durations.order,
            "slowest" to task.durations.slowest.map {
                linkedMapOf("className" to it.className, "durationMs" to it.durationMs, "result" to it.result)
            },
            "longPole" to task.durations.longPole?.let {
                linkedMapOf(
                    "className" to it.className,
                    "durationMs" to it.durationMs,
                    "totalMs" to it.totalMs,
                    "sharePercent" to it.sharePercent,
                )
            },
            "alwaysRun" to task.durations.alwaysRun?.let { cost ->
                linkedMapOf(
                    "totalMsPerRun" to cost.totalMsPerRun,
                    "entries" to cost.entries.map {
                        linkedMapOf("className" to it.className, "durationMs" to it.durationMs, "runs" to it.runs)
                    },
                )
            },
            "spread" to task.durations.spread.map {
                linkedMapOf("className" to it.className, "minMs" to it.minMs, "maxMs" to it.maxMs, "runs" to it.runs)
            },
            "forks" to task.durations.forks?.let {
                linkedMapOf(
                    "enabled" to it.enabled,
                    "own" to it.own,
                    "computed" to it.computed,
                    "reason" to it.reason,
                    "cores" to it.cores,
                )
            },
            "notForkSafe" to task.durations.notForkSafe,
        ),
    )

    private fun resultCache(cache: ImpactReport.ResultCache) = linkedMapOf(
        "state" to cache.state,
        "refusal" to cache.refusal,
        "reused" to cache.reused.map {
            linkedMapOf("className" to it.className, "run" to it.run, "at" to it.at, "runs" to it.runs)
        },
        "notCacheable" to cache.notCacheable.map { linkedMapOf("reason" to it.key, "count" to it.value) },
        "blocked" to cache.blocked,
        "misses" to cache.misses,
        "tainting" to cache.tainting.map {
            linkedMapOf(
                "class" to it.className,
                "reason" to it.reason,
                "groups" to it.groups,
                "apis" to it.apis,
                "classes" to it.classes,
            )
        },
        "missed" to cache.missed.map {
            linkedMapOf<String, Any?>("class" to it.className, "reason" to it.reason).apply {
                if (it.runs != null) put("runs", it.runs)
            }
        },
    )

    private fun incremental(incremental: ImpactReport.Incremental) = linkedMapOf(
        "state" to incremental.state,
        "reason" to incremental.reason,
        "snapshot" to incremental.snapshotId?.let { linkedMapOf("id" to it, "writtenAt" to incremental.writtenAt) },
        "baseline" to incremental.baseline?.let { linkedMapOf("commit" to it.commit, "writtenAt" to it.writtenAt) },
        "changedSinceSnapshot" to incremental.changedSinceSnapshot,
        "gitDiffSelected" to incremental.gitDiffSelected,
    )

    private fun test(test: ImpactReport.Test) = linkedMapOf(
        "className" to test.className,
        "reason" to test.reason,
        "recognised" to test.recognised,
        "changedFile" to test.changedFile,
        "seedClass" to test.seedClass,
        "reachedClass" to test.reachedClass,
        "path" to test.path.map { linkedMapOf("from" to it.from, "to" to it.to, "kind" to it.kind, "seed" to it.seed) },
    )
}
