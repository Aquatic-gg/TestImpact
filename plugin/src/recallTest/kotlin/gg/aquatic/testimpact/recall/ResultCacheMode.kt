package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode
import java.nio.file.Path

/**
 * The result cache, measured on a small sample of the planned mutants. Every build of the mode is a first run with the cache on,
 * so each class is a candidate and only the cache decides which of them run; the entries come from three green builds of the
 * unmutated tree (see [ResultCachePreparation]). A mutant escapes when the cache leaves out a class the mutant broke.
 *
 * The tree carries the [KeyInputEdit]s while the mode runs, so the mutants of those files are the key-input mutants: the
 * constants of a clock-reading definer whose users only read the value, a class that reads only a duration and a clock-reading
 * class named in `resultCacheTrust`. Each must leave the classes that test it reusable, and each mutant there must move their keys.
 */
internal object ResultCacheMode : HarnessMode {
    override val id: String = "result-cache"
    override val selection: SelectionMode = SelectionMode.RESULT_CACHE
    override val incremental: Boolean = false
    override val resultCache: Boolean = true

    /** The first planned mutants, which take the kinds in turn, so every kind is measured while the build count stays small. */
    private const val SAMPLE = 8

    /** More mutants of the constants of the file that holds the clock property. */
    private const val IN_DEFINER = 4

    override fun sample(planned: List<Mutant>): List<Mutant> = planned.take(SAMPLE)

    /** More mutants of each class that holds a [KeyInputEdit.DURATION] or [KeyInputEdit.TRUSTED] property. */
    private const val IN_CLASS = 2

    /** Body mutants forced into the sample for the file each [Narrowing] looks up by name. */
    private const val IN_TARGET = 2

    override fun sample(planned: List<Mutant>, environment: ModeEnvironment, ready: PreparedMode): List<Mutant> =
        sample(planned, environment.project, ready.keyInputs, Narrowing.CORPUS)

    /** [inputs] is the file each key-input edit changes, as the prepared mode decided. */
    fun sample(planned: List<Mutant>, project: Path, inputs: Map<KeyInputEdit, String>, narrowings: List<Narrowing>): List<Mutant> {
        val insertions = inputs.mapNotNull { (input, path) -> input.insertionLine(project.resolve(path))?.let { path to it } }.toMap()
        val usable = planned.filterNot { mutant -> insertions[mutant.path]?.let { mutant.line > it } == true }
        val head = usable.take(SAMPLE)
        val rest = usable.drop(SAMPLE)
        val constants = rest.filter { it.kind == MutantKind.CHANGE_CONSTANT && it.path == inputs[KeyInputEdit.CONSTANT] }.take(IN_DEFINER)
        val classes = listOf(KeyInputEdit.DURATION, KeyInputEdit.TRUSTED).flatMap { input ->
            inputs[input]?.let { path -> rest.filter { it.path == path }.take(IN_CLASS) }.orEmpty()
        }
        val targets = narrowings.filter { it.appliesTo(project) }.flatMap { narrowing ->
            val inTarget = usable.filter { it.path == narrowing.target && it.kind != MutantKind.CHANGE_RESOURCE }
            MutantSampler.sample(inTarget, FORCED_SEED, perKind = 1).take(IN_TARGET)
        }
        return (head + constants + classes + targets).distinctBy { it.id }
    }

    /** The seed of the forced draw, fixed so the same corpus always measures the same mutants of a narrowing's target. */
    private const val FORCED_SEED = 48L

    override fun prepare(environment: ModeEnvironment): PreparedMode = ResultCachePreparation.of(environment)

    override fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String? = null
}
