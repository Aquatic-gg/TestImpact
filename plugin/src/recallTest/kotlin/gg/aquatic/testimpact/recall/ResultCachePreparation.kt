package gg.aquatic.testimpact.recall

import java.nio.file.Files
import java.nio.file.Path

/**
 * The state of the result-cache mode before a selecting build: the clock property of [ClockedConstant] in the constant file of
 * the environment, and the entries that three green builds of that tree left in the cache. Every later build of the mode runs
 * on the same tree plus one mutant, so a class the mutant does not reach has an entry that is old enough to be reused.
 */
internal class ResultCachePreparation private constructor(
    private val project: Path,
    private val file: String?,
    override val fault: String?,
) : PreparedMode {
    private var original: ByteArray? = null

    override fun touches(mutant: Mutant): Boolean = false

    override fun enter() {
        val path = file?.let(project::resolve) ?: return
        val bytes = Files.readAllBytes(path)
        val edited = ClockedConstant.withClock(bytes) ?: return
        original = bytes
        Files.write(path, edited)
    }

    override fun exit() {
        val bytes = original ?: return
        Files.write(project.resolve(checkNotNull(file)), bytes)
        original = null
    }

    override fun close() {}

    companion object {
        /** The cache reuses a class once this many distinct builds passed it with its key. */
        const val PRIMES = 3

        fun of(environment: ModeEnvironment): ResultCachePreparation {
            val bare = ResultCachePreparation(environment.project, environment.constantFile, null)
            bare.enter()
            val fault = try {
                prime(environment.runs)
            } finally {
                bare.exit()
            }
            return ResultCachePreparation(environment.project, environment.constantFile, fault)
        }

        private fun prime(runs: BuildRuns): String? {
            repeat(PRIMES) { round ->
                val selected = runs.cached()
                val failing = selected.results.values.flatMap { it.failing }
                val why = when {
                    selected.problems.isNotEmpty() -> selected.problems.joinToString("; ")
                    failing.isNotEmpty() -> "${failing.size} class(es) failed: ${failing.sorted().take(MAX_NAMED).joinToString()}"
                    selected.results.isEmpty() -> "it ran no test"
                    else -> null
                }
                if (why != null) return "the priming build ${round + 1} of $PRIMES for the result cache was not green: $why"
            }
            return null
        }

        private const val MAX_NAMED = 5
    }
}
