package gg.aquatic.testimpact.gradle.internal

import gg.aquatic.testimpact.escalation.state.RedState
import gg.aquatic.testimpact.escalation.state.RunResult
import gg.aquatic.testimpact.fallback.FullRunRule
import gg.aquatic.testimpact.gradle.CachedEntry
import gg.aquatic.testimpact.gradle.TaskOutcome
import gg.aquatic.testimpact.gradle.TaskSelection
import gg.aquatic.testimpact.results.KeyRefusal
import gg.aquatic.testimpact.results.ResultStore
import gg.aquatic.testimpact.results.Taint
import java.util.EnumMap
import java.util.TreeMap

/**
 * Decides which classes of a decision the result cache leaves out. It only ever removes classes from what would run,
 * so every refusal leaves the decision as it was.
 *
 * Eligible are a selection (or an empty one) and a full run that no request of the user and no failure caused: the
 * first run, a change of build logic, a wide change, a dependency or a toolchain change. Refused: any other mode than
 * `auto`, any red memory of the task (a failure not yet cleared by a green full run), classes the graph could not
 * read, and a store that cannot be reached. A class is reused when it has a key, no red mark and a green entry that
 * [MIN_RUNS] builds recorded.
 *
 * Only classes that run green under one key add to that entry, so counts grow in builds that run the class: a full
 * run of a cacheable rule (first run, build logic, wide change, dependency or toolchain change) runs every class, and
 * a selection runs the classes the diff reaches, build after build while the diff stays the same. A build whose
 * decision is empty ran nothing: it reuses and records nothing, and it leaves every count where it was.
 */
internal object ResultCacheLookup {
    /** Distinct builds that must have passed a key before a class is left out. */
    const val MIN_RUNS: Int = 3

    private val FULL_RULES: Set<String> = listOf(
        FullRunRule.FIRST_RUN,
        FullRunRule.BUILD_LOGIC,
        FullRunRule.WIDE_CHANGE,
        FullRunRule.DEPENDENCY_CHANGE,
        FullRunRule.TOOLCHAIN_CHANGE,
    ).mapTo(HashSet()) { it.id }

    /**
     * The keys of one task's classes, or why there are none.
     *
     * @property cacheable the concrete top-level test classes, the only ones that can be reused.
     * @property topLevel every top-level class of the test roots: what a full run lists once classes are left out.
     */
    sealed interface Keys {
        class Unavailable(val reason: String) : Keys

        class Available(
            val cacheable: List<String>,
            val topLevel: List<String>,
            val keyOf: (String) -> String?,
            val refusalOf: (String) -> KeyRefusal?,
            val taintsOf: (String) -> List<Taint> = { emptyList() },
        ) : Keys
    }

    /**
     * @property decision the decision without the reused classes; the same instance when nothing was reused.
     * @property keys the key of every keyed class that is not reused and may run: what a green run records.
     */
    class Result(val decision: TaskSelection, val outcome: ResultCacheOutcome, val keys: Map<String, String> = emptyMap())

    /**
     * @param fired every fallback rule the change set triggers, see [gg.aquatic.testimpact.fallback.FallbackRules.firedBy]:
     * the decision names only the first, and one rule outside the cacheable set is enough to refuse.
     * @param keys computed only when every other check passed, because it reads the class graph.
     */
    fun apply(
        decision: TaskSelection,
        mode: TestImpactMode,
        red: RedState,
        store: ResultStore,
        fired: Set<FullRunRule> = emptySet(),
        keys: () -> Keys,
    ): Result {
        refusal(decision, mode, red, fired)?.let { return Result(decision, ResultCacheOutcome(0, it)) }
        val available = when (val found = keys()) {
            is Keys.Unavailable -> return Result(decision, ResultCacheOutcome(0, found.reason))
            is Keys.Available -> found
        }
        val full = decision.outcome == TaskOutcome.FULL
        val wanted = if (full) available.cacheable else decision.selected.map { it.className }.distinct().sorted()
        val reused = ArrayList<CachedEntry>()
        val running = TreeMap<String, String>()
        val notCacheable = EnumMap<KeyRefusal, Int>(KeyRefusal::class.java)
        val taints = HashMap<Taint, Int>()
        var blocked = 0
        var misses = 0
        val missed = ArrayList<ClassMiss>()
        for (name in wanted) {
            val why = available.refusalOf(name)
            val key = if (why == null) available.keyOf(name) else null
            when {
                key == null -> {
                    notCacheable.merge(why ?: KeyRefusal.NO_CONTENT_KEY, 1, Int::plus)
                    for (taint in available.taintsOf(name)) taints.merge(taint, 1, Int::plus)
                }
                store.isRed(name) -> {
                    blocked++
                    missed.add(ClassMiss(name, MissReason.RED))
                    running[name] = key
                }
                else -> {
                    val entry = store.green(key)
                    if (entry == null || entry.runs < MIN_RUNS) {
                        misses++
                        missed.add(
                            if (entry == null) ClassMiss(name, MissReason.NO_ENTRY)
                            else ClassMiss(name, MissReason.FEW_RUNS, entry.runs),
                        )
                        running[name] = key
                    } else {
                        reused.add(CachedEntry(name, entry.runId, entry.at, entry.runs))
                    }
                }
            }
        }
        val tainting = taints.map { Tainting(it.key, it.value) }
            .sortedWith(compareBy({ -it.classes }, { it.taint.source }, { it.taint.reason }))
            .take(ResultCacheOutcome.MAX_TAINTING)
        val outcome = ResultCacheOutcome(reused.size, null, notCacheable.toMap(), blocked, misses, tainting, missed)
        if (reused.isEmpty()) return Result(decision, outcome, running)
        return Result(without(decision, available, reused), outcome, running)
    }

    private fun refusal(decision: TaskSelection, mode: TestImpactMode, red: RedState, fired: Set<FullRunRule>): String? = when {
        mode != TestImpactMode.AUTO -> "mode is not auto"
        decision.outcome == TaskOutcome.EMPTY -> "no class is selected"
        decision.outcome == TaskOutcome.FULL && decision.fullRule !in FULL_RULES ->
            "the run is full because of ${decision.fullRule}"
        fired.any { it.id !in FULL_RULES } ->
            "the change set triggers ${fired.first { it.id !in FULL_RULES }.id}"
        red.isCorrupt() || red.fullRunRequired || red.unknownFailure || red.red.isNotEmpty() ||
            (red.lastResult != null && red.lastResult != RunResult.GREEN) ->
            "an earlier run of the task failed or was not finished"
        else -> null
    }

    private fun without(decision: TaskSelection, keys: Keys.Available, reused: List<CachedEntry>): TaskSelection {
        val names = reused.mapTo(HashSet()) { it.className }
        val cached = reused.sortedBy { it.className }
        if (decision.outcome == TaskOutcome.FULL) {
            val remaining = keys.topLevel.filter { it !in names }
            if (remaining.isEmpty()) {
                return decision.copy(
                    outcome = TaskOutcome.EMPTY, fullRule = null, fullDetail = null, selected = emptyList(),
                    cached = cached,
                )
            }
            return decision.copy(cached = cached, runClasses = remaining)
        }
        val left = decision.selected.filter { it.className !in names }
        return decision.copy(
            outcome = if (left.isEmpty()) TaskOutcome.EMPTY else TaskOutcome.SELECTED,
            selected = left,
            cached = cached,
        )
    }
}
