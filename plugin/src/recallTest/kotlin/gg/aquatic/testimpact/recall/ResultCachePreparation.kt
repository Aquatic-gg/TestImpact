package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path

/**
 * The state of the result-cache mode before a selecting build: the [KeyInputEdit] edits of the environment, and the entries that
 * three green builds of that tree left in the cache. Every later build of the mode runs on the same tree plus one mutant, so a
 * class the mutant does not reach has an entry that is old enough to be reused.
 *
 * One more build of the primed, unmutated tree records [reusedAtStart]. A mutant of an edited file proves something only when a
 * class it broke was reused there: otherwise the class ran anyway and its key was never put to the test, so [faults] names the
 * mutant and [unchecked] the edit no mutant reached.
 */
internal class ResultCachePreparation private constructor(
    private val project: Path,
    private val edits: Map<KeyInputEdit, String>,
    override val trust: List<String>,
    override val fault: String?,
    private val reusedAtStart: Set<String>,
    private val narrowings: List<Narrowing>,
) : PreparedMode {
    private val originals = LinkedHashMap<String, ByteArray>()
    private val measured = mutableSetOf<KeyInputEdit>()
    private val reached = mutableSetOf<KeyInputEdit>()
    private val faulted = mutableSetOf<KeyInputEdit>()
    private val narrowingMeasured = mutableSetOf<Narrowing>()
    private val narrowingReached = mutableSetOf<Narrowing>()

    override fun touches(mutant: Mutant): Boolean = false

    override fun enter() {
        for ((input, file) in edits) {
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
        val input = edits.entries.firstOrNull { it.value == mutant.path }?.key ?: return emptyList()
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

    private fun uncheckedEdits(): List<String> = KeyInputEdit.entries.filter { it !in reached && it !in faulted }.map { input ->
        val file = edits[input]
        when {
            file == null -> "harness fault, no file qualified for the ${input.label} edit (${requirement(input)}), so it was never checked"
            input in measured -> "harness fault, no measured mutant of $file broke a class, so the ${input.label} edit was never checked"
            else -> "harness fault, no mutant of $file compiled and applied, so the ${input.label} edit was never checked"
        }
    }

    private fun requirement(input: KeyInputEdit): String = when (input) {
        KeyInputEdit.CONSTANT -> "a planned constant mutant above the inserted constant in a Kotlin file that can take the clocked constant"
        KeyInputEdit.DURATION, KeyInputEdit.TRUSTED ->
            "a production Kotlin class that is no service provider and has a planned mutant above the inserted property"
    }

    override fun close() {}

    private class Primed(val fault: String?, val reused: Set<String>)

    companion object {
        /** The cache reuses a class once this many distinct builds passed it with its key. */
        const val PRIMES = 3

        /** The builds before the first mutant: the [PRIMES] and the one that records what the primed tree reuses. */
        const val BUILDS = PRIMES + 1

        fun of(environment: ModeEnvironment, narrowings: List<Narrowing> = Narrowing.CORPUS): ResultCachePreparation {
            val edits = environment.keyInputs
            val trust = edits.mapNotNull { (input, file) -> input.trust(environment.project.resolve(file)) }
            val applicable = narrowings.filter { it.appliesTo(environment.project) }
            val bare = ResultCachePreparation(environment.project, edits, trust, null, emptySet(), applicable)
            bare.enter()
            val primed = try {
                prime(environment.runs, trust)
            } finally {
                bare.exit()
            }
            return ResultCachePreparation(environment.project, edits, trust, primed.fault, primed.reused, applicable)
        }

        private fun prime(runs: BuildRuns, trust: List<String>): Primed {
            repeat(PRIMES) { round ->
                notGreen(runs.cached(trust))?.let {
                    return Primed("the priming build ${round + 1} of $PRIMES for the result cache was not green: $it", emptySet())
                }
            }
            val start = runs.cached(trust)
            notGreen(start)?.let { return Primed("the build of the primed, unmutated tree was not green: $it", emptySet()) }
            return Primed(null, start.records.values.flatMapTo(HashSet()) { it.reused.keys })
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
