package gg.aquatic.testimpact.report

/** `report.txt`: the short, human-readable form of a report. */
internal object ReportText {

    const val MAX_LISTED_FILES = 50
    const val MAX_LISTED_RED = 50
    const val MAX_LISTED_UNREADABLE = 20
    const val MAX_LISTED_REUSED = 20
    const val MAX_LISTED_MISSED = 20
    const val MAX_LISTED_ORDER = 50

    fun render(report: ImpactReport): String {
        val lines = ArrayList<String>()
        val changes = report.changes
        when (changes.state) {
            ImpactReport.State.KNOWN -> {
                lines.add(
                    "base ${changes.baseRef} ${abbreviate(changes.baseCommit)} merge-base " +
                        "${abbreviate(changes.mergeBase)}: ${changes.files.size} changed files",
                )
                changes.files.take(MAX_LISTED_FILES).forEach { lines.add("  ${oneLine(it.path)}") }
                if (changes.files.size > MAX_LISTED_FILES) lines.add("  and ${changes.files.size - MAX_LISTED_FILES} more")
            }

            ImpactReport.State.UNKNOWN ->
                lines.add("changes unknown: ${changes.reason}: ${oneLine(changes.detail.orEmpty())}")
        }
        val changedCount = changes.files.size.takeIf { changes.state == ImpactReport.State.KNOWN }
        report.forced?.let { lines.add("full run forced: ${describe(it)}") }
        for (task in report.tasks) {
            val counts = task.counts
            if (task.result == ImpactReport.Result.FULL || counts == null) {
                lines.add("${task.path} full run: ${task.rule?.let(::describe).orEmpty()}")
            } else {
                lines.add(
                    "${task.path} selected ${counts.selected} of ${counts.candidates} test classes " +
                        "(${counts.recognised} recognised) in ${task.durationMs} ms",
                )
                task.tests.forEach { lines.add("  ${testLine(it)}") }
            }
            task.unreadable.take(MAX_LISTED_UNREADABLE).forEach { lines.add("  ${unreadableLine(it)}") }
            val hidden = task.unreadable.size - MAX_LISTED_UNREADABLE
            if (hidden > 0) lines.add("  and $hidden more unreadable class files")
            lines.add("  ${memoryLine(task.redMemory)}")
            task.incremental?.let { lines.add("  ${incrementalLine(it, changedCount)}") }
            task.resultCache?.let { cache ->
                lines.add("  ${resultCacheLine(cache)}")
                cache.reused.take(MAX_LISTED_REUSED).forEach { lines.add("    ${reusedLine(it)}") }
                if (cache.reused.size > MAX_LISTED_REUSED) lines.add("    and ${cache.reused.size - MAX_LISTED_REUSED} more")
                missedLines(cache).forEach { lines.add("    $it") }
                taintingLine(cache)?.let { lines.add("    $it") }
            }
            durationLines(task.durations).forEach { lines.add("  $it") }
        }
        val durations = report.durations
        lines.add(
            "analysis ${durations.totalMs} ms (detection ${durations.detectionMs} ms, " +
                "selection ${durations.selectionMs} ms)",
        )
        return lines.joinToString("\n", postfix = "\n")
    }

    /** `<test> <- <changed file>: <seed class> <-KIND- ... <- <reached class>` plus the reason when it is not plain. */
    fun testLine(test: ImpactReport.Test): String {
        val chain = StringBuilder(test.seedClass)
        for (step in test.path) chain.append(" <-").append(step.seed ?: step.kind).append("- ").append(step.from)
        val notes = ArrayList<String>()
        if (test.reason == "GLOBAL") notes.add(ReportRules.globalText(test.reachedClass))
        if (test.reason == "UNREADABLE") notes.add(ReportRules.unreadableText(test.seedClass))
        if (!test.recognised) notes.add("not recognised as a test class")
        val suffix = if (notes.isEmpty()) "" else " (${notes.joinToString("; ")})"
        return oneLine("${test.className} <- ${test.changedFile}: $chain$suffix")
    }

    fun unreadableLine(item: ImpactReport.Unreadable): String =
        oneLine("unreadable class file ${item.className} at ${item.location}: ${item.problem}")

    /** `red memory: ...`; a missing or damaged state file is never worded as a green verdict. */
    fun memoryLine(memory: RedMemory): String = when {
        memory.state == RedMemory.MemoryState.NONE -> "red memory: none"
        memory.state == RedMemory.MemoryState.DAMAGED -> "red memory: damaged, a full run is owed, no verdict"
        memory.verdict -> "red memory: verdict green (last full run green, nothing owed)"
        else -> {
            val parts = ArrayList<String>()
            parts.add(if (memory.fullRunRequired) "full run required" else "no full run owed")
            if (memory.lastPhase != null && memory.lastResult != null) {
                parts.add(oneLine("last ${memory.lastPhase} ${memory.lastResult}"))
            }
            if (memory.quickNotRun != null) {
                parts.add("quick run stopped at the first failure, ${memory.quickNotRun} red not run")
            }
            if (memory.unknownFailure) parts.add("unknown failure")
            if (memory.red.isNotEmpty()) {
                val shown = memory.red.take(MAX_LISTED_RED).joinToString(", ") { oneLine(it) }
                val more = memory.red.size - MAX_LISTED_RED
                parts.add("red: $shown" + if (more > 0) " and $more more" else "")
            }
            "red memory: ${parts.joinToString(", ")}"
        }
    }

    /** `durations: none|damaged, ignored`, or `run order: ...` and `slowest: ...` of a known history. */
    fun durationLines(durations: ImpactReport.RunDurations): List<String> {
        if (durations.state == ImpactReport.DurationState.DAMAGED) return listOf("durations: damaged, ignored")
        if (durations.state == ImpactReport.DurationState.NONE) return listOf("durations: none")
        val lines = ArrayList<String>()
        if (durations.order.isNotEmpty()) {
            val shown = durations.order.take(MAX_LISTED_ORDER).joinToString(", ") { oneLine(it) }
            val more = durations.order.size - MAX_LISTED_ORDER
            lines.add("run order: $shown" + if (more > 0) " and $more more" else "")
        }
        if (durations.slowest.isNotEmpty()) {
            lines.add("slowest: " + durations.slowest.joinToString(", ") { "${oneLine(it.className)} ${it.durationMs} ms" })
        }
        durations.longPole?.let {
            lines.add("long pole: ${oneLine(it.className)} ${it.durationMs} ms = ${it.sharePercent}% of ${it.totalMs} ms")
        }
        durations.alwaysRun?.let { cost ->
            val shown = cost.entries.joinToString(", ") { "${oneLine(it.className)} ${it.durationMs} ms, ${it.runs} runs" }
            lines.add("alwaysRun: ${cost.totalMsPerRun} ms per run ($shown)")
        }
        if (durations.spread.isNotEmpty()) {
            lines.add(
                "spread: " + durations.spread.joinToString(", ") {
                    "${oneLine(it.className)} ${it.minMs}..${it.maxMs} ms over ${it.runs} runs"
                },
            )
        }
        durations.forks?.takeIf { it.enabled }?.let {
            lines.add("forks: ${it.computed} of ${it.cores} cores (${it.reason})")
        }
        if (durations.notForkSafe.isNotEmpty()) {
            lines.add("not fork-safe: " + durations.notForkSafe.joinToString(", ") { oneLine(it) })
        }
        return lines
    }

    /** `incremental: ...`; [changed] is the size of the full diff, null when the changes are unknown. */
    fun incrementalLine(incremental: ImpactReport.Incremental, changed: Int?): String = when (incremental.state) {
        "used" -> {
            val of = changed?.let { " of $it" }.orEmpty()
            val git = incremental.gitDiffSelected?.let { ", the git diff would select $it" }.orEmpty()
            val from = incremental.baseline?.let { "baseline ${it.commit}" } ?: "snapshot ${incremental.snapshotId}"
            oneLine(
                "incremental: compared with $from of ${incremental.writtenAt}: " +
                    "${incremental.changedSinceSnapshot.size}$of changed files differ$git",
            )
        }

        "ignored" -> oneLine(
            "incremental: ${if (incremental.baseline != null) "baseline" else "snapshot"} ${incremental.snapshotId} " +
                "not used (${incremental.reason}), " +
                "measured from the git base",
        )

        else -> "incremental: no snapshot, measured from the git base"
    }

    /** `result cache: ...`, one line per task. */
    fun resultCacheLine(cache: ImpactReport.ResultCache): String {
        if (cache.state == "refused") return oneLine("result cache: not used (${cache.refusal})")
        val parts = ArrayList<String>()
        parts.add("${cache.reused.size} reused")
        if (cache.misses > 0) parts.add("${cache.misses} not passed often enough")
        if (cache.blocked > 0) parts.add("${cache.blocked} failed lately")
        val unkeyed = cache.notCacheable.values.sum()
        if (unkeyed > 0) {
            parts.add("$unkeyed not cacheable (${cache.notCacheable.entries.joinToString(", ") { "${it.key}: ${it.value}" }})")
        }
        return oneLine("result cache: ${parts.joinToString(", ")}")
    }

    /**
     * `runs, <reason> (<n>): <class> (<runs> builds), ... ... and <n> more`, one line per reason, at most
     * [MAX_LISTED_MISSED] names each.
     */
    fun missedLines(cache: ImpactReport.ResultCache): List<String> =
        cache.missed.groupBy { it.reason }.entries.sortedBy { it.key }.map { (reason, items) ->
            val names = items.take(MAX_LISTED_MISSED).joinToString(", ") { item ->
                if (item.runs != null) "${item.className} (${item.runs} builds)" else item.className
            }
            val more = items.size - MAX_LISTED_MISSED
            oneLine("runs, $reason (${items.size}): $names" + if (more > 0) " ... and $more more" else "")
        }

    /**
     * `tainted by: <class> (<group>: <api>) <n>, ...` plus the hint that names `resultCacheTrust`; null when no class
     * keeps another from having a key.
     */
    fun taintingLine(cache: ImpactReport.ResultCache): String? {
        if (cache.tainting.isEmpty()) return null
        val shown = cache.tainting.joinToString(", ") { item ->
            val calls = item.groups.zip(item.apis).joinToString("; ") { (group, api) -> "$group: $api" }
            val detail = calls.ifEmpty { item.reason }
            "${item.className} ($detail) ${item.classes}"
        }
        return oneLine("tainted by: $shown; vouch for a class with resultCacheTrust if its result never depends on it")
    }

    fun reusedLine(reused: ImpactReport.Reused): String =
        oneLine("reused ${reused.className}: passed in ${reused.runs} builds, last build ${reused.run} at ${reused.at}")

    fun describe(rule: ImpactReport.Rule): String {
        val detail = if (rule.detail.isBlank()) "" else ": ${rule.detail}"
        return oneLine("${rule.text} (${rule.reason})$detail")
    }

    private fun abbreviate(commit: String?): String = commit.orEmpty().take(7)

    private fun oneLine(text: String): String = text.map { if (it < ' ' || it == '\u2028' || it == '\u2029') ' ' else it }
        .joinToString("")
}
