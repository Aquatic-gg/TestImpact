package gg.aquatic.testimpact.report

import gg.aquatic.testimpact.change.ChangeDetection
import gg.aquatic.testimpact.change.ChangeStatus
import gg.aquatic.testimpact.change.ChangedFile
import gg.aquatic.testimpact.change.FileKind
import gg.aquatic.testimpact.change.FileSnapshot
import gg.aquatic.testimpact.durations.DurationRead
import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.fallback.FallbackRules
import gg.aquatic.testimpact.gradle.CachedEntry
import gg.aquatic.testimpact.gradle.internal.IncrementalOutcome
import gg.aquatic.testimpact.gradle.internal.ResultCacheOutcome
import gg.aquatic.testimpact.gradle.internal.SelectionDecision
import gg.aquatic.testimpact.gradle.internal.SelectionOutcome
import gg.aquatic.testimpact.gradle.internal.SelectionSettings
import gg.aquatic.testimpact.gradle.internal.TestImpactMode
import gg.aquatic.testimpact.graph.Edge
import gg.aquatic.testimpact.graph.EdgeKind
import gg.aquatic.testimpact.graph.UnreadableClass
import gg.aquatic.testimpact.seed.SeedRules
import gg.aquatic.testimpact.select.ReachPath
import gg.aquatic.testimpact.select.SeedSet
import gg.aquatic.testimpact.select.SelectReason
import gg.aquatic.testimpact.select.SelectedTest
import gg.aquatic.testimpact.select.Selection

internal object ReportFixtures {

    val scrubber = PathScrubber(emptyList())

    fun changedCore(): ChangeDetection.Known = ChangeDetection.Known(
        baseRef = "main",
        baseCommit = "0123456789abcdef",
        mergeBase = "fedcba9876543210",
        files = listOf(
            ChangedFile(
                ChangeStatus.MODIFIED,
                FileSnapshot("a/src/main/java/a/Core.java", FileKind.SOURCE, listOf("a.Core")),
                FileSnapshot("a/src/main/java/a/Core.java", FileKind.SOURCE, listOf("a.Core")),
            ),
        ),
    )

    fun changedTwoModules(): ChangeDetection.Known = ChangeDetection.Known(
        baseRef = "main",
        baseCommit = "0123456789abcdef",
        mergeBase = "fedcba9876543210",
        files = listOf("a", "b").map { module ->
            val path = "$module/src/main/java/$module/Core.java"
            ChangedFile(
                ChangeStatus.MODIFIED,
                FileSnapshot(path, FileKind.SOURCE, listOf("$module.Core")),
                FileSnapshot(path, FileKind.SOURCE, listOf("$module.Core")),
            )
        },
    )

    fun reachedTest(): SelectedTest = SelectedTest(
        className = "c.ServiceTest",
        path = ReachPath(
            origin = "a/src/main/java/a/Core.java",
            start = "a.Core",
            edges = listOf(
                Edge("c.Service", "a.Core", EdgeKind.REFERENCE),
                Edge("c.ServiceTest\$Inner", "c.Service", EdgeKind.REFERENCE),
            ),
        ),
        reason = SelectReason.REACHED,
        recognised = true,
    )

    fun globalTest(): SelectedTest = SelectedTest(
        className = "c.OtherTest",
        path = ReachPath("a/src/main/java/a/Core.java", "a.Core", listOf(Edge("c.Ext", "a.Core", EdgeKind.SUPERTYPE))),
        reason = SelectReason.GLOBAL,
        recognised = false,
    )

    fun known(taskPath: String, tests: List<SelectedTest>, candidates: Int = 2, unreadable: List<UnreadableClass> = emptyList()) =
        Selection.Known(taskPath, tests, recognisedCount = candidates, candidateCount = candidates, unreadable = unreadable)

    fun unreadableTest(): SelectedTest = SelectedTest(
        className = "c.BrokenTest",
        path = ReachPath("/r/proj/c/Broken.class", "c.Broken", listOf(Edge("c.BrokenTest", "c.Broken", EdgeKind.REFERENCE))),
        reason = SelectReason.UNREADABLE,
        recognised = true,
    )

    /**
     * The report of runs that all read [detection] and [seeds], decided with the default settings in mode `auto`. The
     * first task (by path) carries [detectionMs], so the report's detection time equals it.
     */
    fun report(
        selections: List<Selection>,
        detection: ChangeDetection = changedCore(),
        seeds: SeedSet = SeedSet(emptyList()),
        detectionMs: Long = 0,
        selectionMs: Map<String, Long> = emptyMap(),
        scrubber: PathScrubber = this.scrubber,
        project: String = ":c",
        settings: SelectionSettings = SelectionSettings.of(null, 60, 12, emptySet(), emptySet()),
        changeRule: FallbackRules.Verdict? = null,
        memory: Map<String, RedState> = emptyMap(),
        incremental: Map<String, IncrementalOutcome> = emptyMap(),
        resultCache: Map<String, ResultCacheOutcome> = emptyMap(),
        cached: Map<String, List<CachedEntry>> = emptyMap(),
        durations: Map<String, DurationRead> = emptyMap(),
        ordering: Boolean = false,
        durationRules: SeedRules = settings.rules,
        forkSetting: ForkSetting = ForkSetting.OFF,
    ): ImpactReport {
        val first = selections.minOfOrNull { it.taskPath }
        val outcomes = selections.map { selection ->
            val detected = if (selection.taskPath == first) detectionMs else 0L
            val millis = detected + (selectionMs[selection.taskPath] ?: 0L)
            val outcome = incremental[selection.taskPath]
            val decided = if (changeRule != null) {
                val decision = SelectionDecision.fallback(selection.taskPath, TestImpactMode.AUTO, changeRule, detection, millis)
                SelectionOutcome(decision, detection, detectionMillis = detected, changeRule = changeRule.rule, incremental = outcome)
            } else {
                val decision = SelectionDecision.decide(selection, detection, settings, TestImpactMode.AUTO, false, millis)
                SelectionOutcome(decision, detection, seeds, selection, detected, incremental = outcome)
            }
            val reuse = resultCache[selection.taskPath] ?: return@map decided
            decided.copy(
                decision = decided.decision.copy(cached = cached[selection.taskPath].orEmpty()),
                resultCache = reuse,
            )
        }
        return ReportBuilder.build(project, outcomes, scrubber, memory, durations, ordering, durationRules, forkSetting)
    }
}
