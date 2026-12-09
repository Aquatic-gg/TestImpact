package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path

/**
 * The state of the result-cache mode before a selecting build: the [KeyInputEdit] edits it could place, and the entries that
 * three green builds of that tree left in the cache. Every later build of the mode runs on the same tree plus one mutant, so a
 * class the mutant does not reach has an entry that is old enough to be reused.
 *
 * The files are not taken by plan position. The unedited tree is primed first; each candidate file is then probed with only its
 * edit written, and picked only when the tests the plugin selects for it are all classes the primed tree reuses. The picks are
 * primed with their edits, and one whose tests were no longer all reused is dropped. An edit that finds no file is a [skips]
 * line, not a fault.
 *
 * One more build of the final tree records [reusedAtStart]. A mutant of an edited file proves something only when a
 * class it broke was reused there: otherwise the class ran anyway and its key was never put to the test, so [faults] names the
 * mutant and [unchecked] the edit no mutant reached.
 */
internal class ResultCachePreparation private constructor(
    private val project: Path,
    override val keyInputs: Map<KeyInputEdit, String>,
    override val trust: List<String>,
    override val fault: String?,
    private val reusedAtStart: Set<String>,
    private val narrowings: List<Narrowing>,
    private val skipped: List<String> = emptyList(),
) : PreparedMode {
    private val originals = LinkedHashMap<String, ByteArray>()
    private val measured = mutableSetOf<KeyInputEdit>()
    private val reached = mutableSetOf<KeyInputEdit>()
    private val faulted = mutableSetOf<KeyInputEdit>()
    private val narrowingMeasured = mutableSetOf<Narrowing>()
    private val narrowingReached = mutableSetOf<Narrowing>()

    override fun touches(mutant: Mutant): Boolean = false

    override fun skips(): List<String> = skipped

    override fun emptyCacheCheckSkip(): String? =
        if (reusedAtStart.isNotEmpty() && keyInputs.isEmpty() && skipped.size == KeyInputEdit.entries.size) {
            "result-cache measured nothing: no sampled mutant reused a class and every key-input edit was skipped (see above)"
        } else null

    override fun enter() {
        for ((input, file) in keyInputs) {
            val path = project.resolve(file)
            val bytes = Files.readAllBytes(path)
            val edited = input.edit(bytes) ?: continue
            originals[file] = bytes
            Files.write(path, edited)
        }
    }

    override fun exit() {
        for ((file, bytes) in originals) Files.write(project.resolve(file), bytes)
        originals.clear()
    }

    override fun faults(mutant: Mutant, broken: Set<String>): List<String> {
        for (narrowing in narrowings.filter { it.target == mutant.path }) {
            narrowingMeasured += narrowing
            if (broken.any { it.substringBefore('$') == narrowing.test }) narrowingReached += narrowing
        }
        val input = keyInputs.entries.firstOrNull { it.value == mutant.path }?.key ?: return emptyList()
        measured += input
        if (broken.isEmpty()) return emptyList()
        if (broken.any { it.substringBefore('$') in reusedAtStart }) {
            reached += input
            return emptyList()
        }
        faulted += input
        val named = broken.sorted().take(MAX_NAMED).joinToString()
        return listOf(
            "${mutant.id}: harness fault, none of the classes it broke ($named) was reused by the build of the primed, unmutated " +
                "tree, so the ${input.label} edit was never checked",
        )
    }

    override fun unchecked(): List<String> = uncheckedEdits() + uncheckedNarrowings()

    private fun uncheckedNarrowings(): List<String> = narrowings.mapNotNull { narrowing ->
        when {
            narrowing.test !in reusedAtStart ->
                "harness fault, narrowing ${narrowing.label}: ${narrowing.test} not reused at start, so the narrowing was never checked"
            narrowing in narrowingReached -> null
            narrowing in narrowingMeasured ->
                "harness fault, narrowing ${narrowing.label}: no measured mutant of ${narrowing.target} broke ${narrowing.test}, so the narrowing was never checked"
            else ->
                "harness fault, narrowing ${narrowing.label}: no mutant of ${narrowing.target} was measured, so the narrowing was never checked"
        }
    }

    private fun uncheckedEdits(): List<String> = keyInputs.keys.filter { it !in reached && it !in faulted }.map { input ->
        val file = keyInputs.getValue(input)
        if (input in measured) "harness fault, no measured mutant of $file broke a class, so the ${input.label} edit was never checked"
        else "harness fault, no mutant of $file compiled and applied, so the ${input.label} edit was never checked"
    }

    override fun close() {}

    /** [relevant] are the tasks of the start build that ran a class or reused one. */
    private class Primed(val fault: String?, val reused: Set<String>, val relevant: Set<String> = emptySet())

    /** A file that qualified for an edit and the test classes the plugin selected for it alone. */
    private class Pick(val file: String, val affected: Set<String>)

    companion object {
        /** The cache reuses a class once this many distinct builds passed it with its key. */
        const val PRIMES = 3

        /** The builds before the first mutant: the [PRIMES] and the one that records what the primed tree reuses. */
        const val BUILDS = PRIMES + 1

        /** The constant candidates probed before the edit is skipped. */
        const val CONSTANT_PROBES = 3

        /** The class candidates probed, shared by the duration and the trusted edit, before the rest is skipped. */
        const val CLASS_PROBES = 6

        fun of(environment: ModeEnvironment, narrowings: List<Narrowing> = Narrowing.CORPUS): ResultCachePreparation {
            val project = environment.project
            val runs = environment.runs
            val applicable = narrowings.filter { it.appliesTo(project) }
            val unedited = prime(runs, emptyList())
            if (unedited.fault != null) return ResultCachePreparation(project, emptyMap(), emptyList(), unedited.fault, emptySet(), applicable)
            val skips = LinkedHashMap<KeyInputEdit, String>()
            val picks = pick(environment, unedited.reused, unedited.relevant, skips)
            var reused = unedited.reused
            var trust = trustOf(project, picks)
            if (picks.isNotEmpty()) {
                val primed = withEdits(project, picks) { prime(runs, trust) }
                if (primed.fault != null) return prepared(project, picks, trust, primed.fault, emptySet(), applicable, skips)
                reused = primed.reused
                var rounds = picks.size
                while (rounds-- > 0) {
                    val dropped = picks.filterValues { !reused.containsAll(it.affected) }.keys
                    if (dropped.isEmpty()) break
                    dropped.forEach { skips[it] = LOST }
                    picks.keys.removeAll(dropped)
                    trust = trustOf(project, picks)
                    if (picks.isEmpty()) {
                        reused = unedited.reused
                        break
                    }
                    val start = withEdits(project, picks) { start(runs, trust) }
                    if (start.fault != null) return prepared(project, picks, trust, start.fault, emptySet(), applicable, skips)
                    reused = start.reused
                }
            }
            return prepared(project, picks, trust, null, reused, applicable, skips)
        }

        private fun prepared(
            project: Path,
            picks: Map<KeyInputEdit, Pick>,
            trust: List<String>,
            fault: String?,
            reused: Set<String>,
            narrowings: List<Narrowing>,
            skips: Map<KeyInputEdit, String>,
        ): ResultCachePreparation = ResultCachePreparation(
            project, picks.mapValues { it.value.file }, trust, fault, reused, narrowings,
            skips.entries.sortedBy { it.key.ordinal }.map { "${it.key.label} edit skipped: ${it.value}" },
        )

        private fun trustOf(project: Path, picks: Map<KeyInputEdit, Pick>): List<String> =
            picks.mapNotNull { (input, pick) -> input.trust(project.resolve(pick.file)) }

        /**
         * The file each edit takes, from the candidates of [environment] in plan order: the first whose probe reaches only classes
         * [reused] by the unedited primed tree, judged on its [relevant] tasks. [skips] gets the reason of every edit that found none.
         */
        private fun pick(
            environment: ModeEnvironment,
            reused: Set<String>,
            relevant: Set<String>,
            skips: MutableMap<KeyInputEdit, String>,
        ): LinkedHashMap<KeyInputEdit, Pick> {
            val project = environment.project
            val runs = environment.runs
            val picks = LinkedHashMap<KeyInputEdit, Pick>()
            val candidates = environment.keyInputs

            fun probeFirst(input: KeyInputEdit, files: List<String>): Pair<Pick?, Int> {
                var probed = 0
                for (file in files) {
                    probed++
                    val affected = probe(project, runs, input, file, relevant) ?: continue
                    if (affected.isNotEmpty() && reused.containsAll(affected)) return Pick(file, affected) to probed
                }
                return null to probed
            }

            val constants = candidates[KeyInputEdit.CONSTANT].orEmpty().take(CONSTANT_PROBES)
            val constant = probeFirst(KeyInputEdit.CONSTANT, constants)
            constant.first?.let { picks[KeyInputEdit.CONSTANT] = it }
            noPick(KeyInputEdit.CONSTANT, constant.first, constant.second, skips)

            val classes = candidates[KeyInputEdit.DURATION].orEmpty().filter { it != constant.first?.file }.take(CLASS_PROBES)
            var next = 0
            var firstProbed = 0
            for (input in listOf(KeyInputEdit.DURATION, KeyInputEdit.TRUSTED)) {
                val (found, probed) = probeFirst(input, classes.drop(next))
                next += probed
                found?.let { picks[input] = it }
                if (input == KeyInputEdit.DURATION && found == null) firstProbed = probed
                if (found == null && probed == 0 && classes.isNotEmpty() && firstProbed == 0) {
                    skips[input] = "no class candidate left after the duration-only pick ($next probed, at most $CLASS_PROBES)"
                } else {
                    noPick(input, found, if (probed == 0) firstProbed else probed, skips)
                }
            }
            return picks
        }

        private fun noPick(input: KeyInputEdit, pick: Pick?, probed: Int, skips: MutableMap<KeyInputEdit, String>) {
            if (pick != null) return
            skips[input] =
                if (probed == 0) "no file qualified (${requirement(input)})"
                else "none of the $probed probed files has a git-diff selection whose every test class the primed, unmutated tree reused"
        }

        private const val LOST = "the tests of its file were no longer all reused once the edits were applied"

        private fun requirement(input: KeyInputEdit): String = when (input) {
            KeyInputEdit.CONSTANT -> "a planned constant mutant above the inserted constant in a Kotlin file that can take the clocked constant"
            KeyInputEdit.DURATION, KeyInputEdit.TRUSTED ->
                "a production Kotlin class that is no service provider and has a planned mutant above the inserted property"
        }

        /**
         * The test classes the plugin selects for the edit of [input] in [file] alone, null when that is unknown: the edit does not
         * apply, a [relevant] task ran in full, the build had a problem, a relevant task has no record, or a record does not say
         * what the change affected. A task outside [relevant] ran and reused no class in the unedited start build, so its first-run
         * or full record says nothing about the edit. The file is put back even when the build throws.
         */
        private fun probe(project: Path, runs: BuildRuns, input: KeyInputEdit, file: String, relevant: Set<String>): Set<String>? {
            val path = project.resolve(file)
            val original = Files.readAllBytes(path)
            val edited = input.edit(original) ?: return null
            Files.write(path, edited)
            val selected = try {
                runs.selecting()
            } finally {
                Files.write(path, original)
            }
            if (selected.problems.isNotEmpty() || relevant.isEmpty()) return null
            val affected = HashSet<String>()
            for (task in relevant) {
                val record = selected.records[task] ?: return null
                if (record.isFull) return null
                affected += record.affected ?: return null
            }
            return affected
        }

        /** Runs [block] with the edit of each pick written, and puts the files back even when it throws. */
        private fun <T> withEdits(project: Path, picks: Map<KeyInputEdit, Pick>, block: () -> T): T {
            val originals = LinkedHashMap<String, ByteArray>()
            try {
                for ((input, pick) in picks) {
                    val path = project.resolve(pick.file)
                    val bytes = Files.readAllBytes(path)
                    val edited = input.edit(bytes) ?: continue
                    originals[pick.file] = bytes
                    Files.write(path, edited)
                }
                return block()
            } finally {
                for ((file, bytes) in originals) Files.write(project.resolve(file), bytes)
            }
        }

        private fun prime(runs: BuildRuns, trust: List<String>): Primed {
            repeat(PRIMES) { round ->
                notGreen(runs.cached(trust))?.let {
                    return Primed("the priming build ${round + 1} of $PRIMES for the result cache was not green: $it", emptySet())
                }
            }
            return start(runs, trust)
        }

        private fun start(runs: BuildRuns, trust: List<String>): Primed {
            val start = runs.cached(trust)
            notGreen(start)?.let { return Primed("the build of the primed, unmutated tree was not green: $it", emptySet()) }
            val relevant = (start.results.keys + start.records.keys).filterTo(LinkedHashSet()) { task ->
                start.results[task]?.executed?.isNotEmpty() == true || start.records[task]?.reused?.isNotEmpty() == true
            }
            return Primed(null, start.records.values.flatMapTo(HashSet()) { it.reused.keys }, relevant)
        }

        private fun notGreen(selected: SelectedRun): String? {
            val failing = selected.results.values.flatMap { it.failing }
            return when {
                selected.problems.isNotEmpty() -> selected.problems.joinToString("; ")
                failing.isNotEmpty() -> "${failing.size} class(es) failed: ${failing.sorted().take(MAX_NAMED).joinToString()}"
                selected.results.isEmpty() -> "it ran no test"
                else -> null
            }
        }

        private const val MAX_NAMED = 5
    }
}
