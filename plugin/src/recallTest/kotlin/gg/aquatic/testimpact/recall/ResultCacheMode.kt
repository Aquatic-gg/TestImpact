package gg.aquatic.testimpact.recall

import gg.aquatic.testimpact.gradle.internal.SelectionMode

/**
 * The result cache, measured on a small sample of the planned mutants. Every build of the mode is a first run with the cache on,
 * so each class is a candidate and only the cache decides which of them run; the entries come from three green builds of the
 * unmutated tree (see [ResultCachePreparation]). A mutant escapes when the cache leaves out a class the mutant broke.
 *
 * The tree carries the clock property of [ClockedConstant] while the mode runs, so the constants of that file are the key-input
 * mutants: their definer reads the clock, their users only read the value.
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

    override fun sample(planned: List<Mutant>, environment: ModeEnvironment): List<Mutant> {
        val file = environment.constantFile
        val insertion = file?.let { ClockedConstant.insertionLine(environment.project.resolve(it)) }
        val usable = planned.filterNot { it.path == file && insertion != null && it.line > insertion }
        val head = usable.take(SAMPLE)
        return head + usable.drop(SAMPLE).filter { it.kind == MutantKind.CHANGE_CONSTANT && it.path == file }.take(IN_DEFINER)
    }

    override fun prepare(environment: ModeEnvironment): PreparedMode = ResultCachePreparation.of(environment)

    override fun expect(line: IncrementalLine?, mutantInPrior: Boolean): String? = null
}
